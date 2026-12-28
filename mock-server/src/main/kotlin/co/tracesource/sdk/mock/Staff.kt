package co.tracesource.sdk.mock

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit

data class Who(val customerId: String, val userId: String)

class Refusal(
    val status: Int,
    val code: String,
    override val message: String,
    val fields: List<Problem> = emptyList(),
) : Exception(message)

private class Shift(val id: String, val role: String, val site: String, var owner: Who, val start: ZonedDateTime, val end: ZonedDateTime)

private class Asked(
    val id: String,
    val type: String,
    var status: String,
    val by: Who,
    val createdAt: Instant,
    val shift: Shift? = null,
    val days: ClosedRange<LocalDate>? = null,
    var takenBy: Who? = null,
)

private class Entry(val id: String, val who: Who, val shiftId: String?, val inAt: Instant, val receivedInAt: Instant) {
    var outAt: Instant? = null
    var receivedOutAt: Instant? = null

    fun status(now: Instant) = if (outAt != null) "closed" else if (now >= inAt + LONGEST_WORK) "needs_correction" else "open"

    companion object {
        /** After this it is a clock-out that someone forgot. */
        val LONGEST_WORK: Duration = Duration.ofHours(16)
    }
}

/** Made-up staff at one made-up hotel, kept in memory. Anyone else has an empty schedule. */
class Staff(private val clock: Clock = Clock.systemUTC()) {
    private val shifts = mutableListOf<Shift>()
    private val asked = mutableListOf<Asked>()
    private val entries = mutableListOf<Entry>()
    private val away = mutableMapOf<Who, MutableMap<LocalDate, Pair<String, String>?>>()
    private var lastId = 0

    init {
        val anna = Who(HOTEL, PEOPLE.getValue("anna"))
        val noor = Who(HOTEL, PEOPLE.getValue("noor"))
        val soon = clock.instant().atZone(CITY).truncatedTo(ChronoUnit.HOURS)
        add(anna, "front-desk", "stockholm-city", soon, 8)
        val offered = listOf(noor to 3L, noor to 9L).map { (who, day) -> add(who, "front-desk", "stockholm-city", at(day, 15, CITY), 8) }
        for (week in 0L..7L) {
            add(anna, "night-porter", "stockholm-city", at(week * 7 + 2, 22, CITY), 8)
            add(anna, "front-desk", "stockholm-city", at(week * 7 + 4, 7, CITY), 8)
            add(anna, "breakfast", "helsinki-harbour", at(week * 7 + 6, 6, ZoneId.of("Europe/Helsinki")), 6)
            add(noor, "night-porter", "stockholm-city", at(week * 7 + 5, 22, CITY), 8)
        }
        offered.forEach { asked += Asked(nextId("req"), "swap", "open", noor, clock.instant(), shift = it) }
    }

    /** Runs one call. Returns what goes inside `data`, or `null` for an empty answer. */
    fun run(operation: String, who: Who, path: Map<String, String>, query: Map<String, String>, body: JsonObject): JsonElement? {
        fun text(name: String) = body[name]?.jsonPrimitive?.contentOrNull
        fun day(name: String) = LocalDate.parse(body.getValue(name).jsonPrimitive.content)
        return when (operation) {
            "listMyShifts" -> {
                val from = moment(query, "from")
                val to = moment(query, "to")
                if (Duration.between(from, to) > Duration.ofDays(62) || from >= to) refuse("to", "OUT_OF_RANGE")
                page(query, shifts.filter { it.owner == who && it.end.toInstant() > from && it.start.toInstant() < to }
                    .sortedBy { it.start }.map(::json))
            }
            "getMyAvailability" -> awayJson(who)
            "markUnavailable" -> {
                val date = LocalDate.parse(path.getValue("date"))
                val today = LocalDate.now(clock.withZone(CITY))
                if (date < today || date > today.plusDays(365)) refuse("date", "OUT_OF_RANGE")
                away.getOrPut(who) { sortedMapOf() }[date] = text("startTime")?.let { it to text("endTime")!! }
                awayJson(who)
            }
            "clearUnavailable" -> null.also { away[who]?.remove(LocalDate.parse(path.getValue("date"))) }
            "listMyRequests" -> page(query, asked.filter { it.by == who }.sortedByDescending { it.createdAt }.map(::json))
            "withdrawRequest" -> {
                val mine = asked.firstOrNull { it.id == path["requestId"] && it.by == who } ?: missing()
                if (mine.status !in setOf("open", "waiting", "withdrawn")) throw Refusal(409, "ALREADY_DECIDED", "It is already decided.")
                mine.status = "withdrawn"
                null
            }
            "requestLeave" -> {
                if (day("firstDay") > day("lastDay")) refuse("lastDay", "END_BEFORE_START")
                json(Asked(nextId("req"), "leave", "waiting", who, clock.instant(), days = day("firstDay")..day("lastDay")).also { asked += it })
            }
            "listSwapOffers" -> page(query, asked.filter { it.isOpenTo(who) }.sortedBy { it.shift!!.start }.map {
                buildJsonObject {
                    put("requestId", it.id)
                    put("shift", json(it.shift!!))
                    put("offeredByName", if (it.by.userId == "emp-102") "Noor" else null)
                }
            })
            "offerShift" -> {
                val shift = shifts.firstOrNull { it.id == text("shiftId") && it.owner == who } ?: missing()
                if (asked.any { it.shift == shift && it.status in setOf("open", "waiting") }) throw Refusal(409, "ALREADY_OFFERED", "This shift is already offered.")
                json(Asked(nextId("req"), "swap", "open", who, clock.instant(), shift = shift).also { asked += it })
            }
            "takeSwapOffer" -> {
                val offer = asked.firstOrNull { it.id == path["requestId"] && it.type == "swap" && it.by.customerId == who.customerId } ?: missing()
                if (!offer.isOpenTo(who)) throw Refusal(409, "OFFER_GONE", "Someone was faster.")
                offer.takenBy = who
                offer.status = "waiting"
                json(offer)
            }
            "listMyTimeEntries" -> page(query, entries.filter { it.who == who }.sortedByDescending { it.inAt }.map(::json))
            "clockIn" -> {
                val at = tapTime(body)
                val shiftId = text("shiftId")
                if (shiftId != null && shifts.none { it.id == shiftId && it.owner == who }) missing()
                val mine = entries.filter { it.who == who }
                if (mine.any { it.isOpen() }) throw Refusal(409, "ALREADY_CLOCKED_IN", "A time is still open.")
                if (mine.any { at >= it.inAt && at < (it.outAt ?: it.inAt) }) throw Refusal(409, "TIME_OVERLAPS", "This is inside an earlier time.")
                json(Entry(nextId("tim"), who, shiftId, at, clock.instant()).also { entries += it })
            }
            "clockOut" -> {
                val at = tapTime(body)
                val mine = entries.filter { it.who == who && it.outAt == null }
                val open = mine.firstOrNull { it.isOpen() }
                    ?: mine.lastOrNull { at >= it.inAt && at <= it.inAt + Entry.LONGEST_WORK }
                    ?: throw Refusal(409, "NOT_CLOCKED_IN", "No time is open.")
                if (at < open.inAt) refuse("at", "OUT_BEFORE_IN")
                open.outAt = at
                open.receivedOutAt = clock.instant()
                json(open)
            }
            else -> throw Refusal(500, "MOCK_GAP", "The mock has no behaviour for $operation.")
        }
    }

    private fun Asked.isOpenTo(who: Who) = type == "swap" && status == "open" && by != who &&
        by.customerId == who.customerId && shift!!.start.toInstant() > clock.instant()

    private fun tapTime(body: JsonObject): Instant {
        val at = ZonedDateTime.parse(body.getValue("at").jsonPrimitive.content).toInstant()
        val now = clock.instant()
        if (at > now + CLOCKS_DIFFER) refuse("at", "TIME_IN_FUTURE")
        if (at < now - LONGEST_DELAY) refuse("at", "TIME_TOO_OLD")
        return minOf(at, now)
    }

    private fun Entry.isOpen() = status(clock.instant()) == "open"

    private fun moment(query: Map<String, String>, name: String): Instant =
        runCatching { ZonedDateTime.parse(query.getValue(name)).toInstant() }.getOrElse { refuse(name, "INVALID") }

    private fun page(query: Map<String, String>, rows: List<JsonElement>): JsonElement {
        val limit = query["limit"]?.toIntOrNull() ?: 50
        val start = query["cursor"]?.removePrefix("c")?.toIntOrNull() ?: 0
        return buildJsonObject {
            put("items", JsonArray(rows.drop(start).take(limit)))
            put("nextCursor", if (start + limit < rows.size) "c${start + limit}" else null)
        }
    }

    private fun awayJson(who: Who) = buildJsonObject {
        put("timeZone", CITY.id)
        put("unavailable", JsonArray(away[who].orEmpty().map { (date, hours) ->
            buildJsonObject {
                put("date", date.toString())
                put("startTime", hours?.first)
                put("endTime", hours?.second)
                put("clashingShiftIds", clashing(who, date..date))
            }
        }))
    }

    private fun clashing(who: Who, days: ClosedRange<LocalDate>) =
        JsonArray(shifts.filter { it.owner == who && it.start.toLocalDate() <= days.endInclusive && it.end.minusNanos(1).toLocalDate() >= days.start }.map { JsonPrimitive(it.id) })

    private fun json(shift: Shift) = buildJsonObject {
        put("shiftId", shift.id)
        put("roleId", shift.role)
        put("siteId", shift.site)
        put("timeZone", shift.start.zone.id)
        put("startsAt", shift.start.format(DateTimeFormatter.ISO_OFFSET_DATE_TIME))
        put("endsAt", shift.end.format(DateTimeFormatter.ISO_OFFSET_DATE_TIME))
        put("updatedAt", "2026-12-01T09:00:00Z")
    }

    private fun json(request: Asked) = buildJsonObject {
        put("requestId", request.id)
        put("type", request.type)
        put("status", request.status)
        put("staffId", request.by.userId)
        put("createdAt", request.createdAt.toString())
        put("decidedAt", JsonNull)
        request.days?.let { days ->
            put("leave", buildJsonObject {
                put("firstDay", days.start.toString())
                put("lastDay", days.endInclusive.toString())
                put("clashingShiftIds", clashing(request.by, days))
            })
        }
        request.shift?.let { shift ->
            put("swap", buildJsonObject {
                put("shift", json(shift))
                put("takenByStaffId", request.takenBy?.userId)
            })
        }
    }

    private fun json(entry: Entry) = buildJsonObject {
        put("entryId", entry.id)
        put("staffId", entry.who.userId)
        put("shiftId", entry.shiftId)
        put("clockedInAt", entry.inAt.toString())
        put("clockedOutAt", entry.outAt?.toString())
        put("status", entry.status(clock.instant()))
        put("receivedInAt", entry.receivedInAt.toString())
        put("receivedOutAt", entry.receivedOutAt?.toString())
        put("sentLate", entry.receivedInAt > entry.inAt + CLOCKS_DIFFER || entry.outAt?.let { entry.receivedOutAt!! > it + CLOCKS_DIFFER } == true)
        put("firstTimes", JsonNull)
        put("correctedAt", JsonNull)
    }

    private fun add(owner: Who, role: String, site: String, start: ZonedDateTime, hours: Long) =
        Shift(nextId("shift"), role, site, owner, start, start.plusHours(hours)).also { shifts += it }

    private fun at(days: Long, hour: Int, zone: ZoneId): ZonedDateTime =
        LocalDate.now(clock.withZone(zone)).plusDays(days).atTime(LocalTime.of(hour, 0)).atZone(zone)

    private fun nextId(kind: String) = "${kind}_mock${++lastId}"
    private fun missing(): Nothing = throw Refusal(404, "NOT_FOUND", "It does not exist.")
    private fun refuse(field: String, code: String): Nothing =
        throw Refusal(422, "VALIDATION_FAILED", "One field is wrong.", listOf(Problem(field, code, "This value is not allowed.")))

    companion object {
        const val HOTEL = "hotel-12"

        /** Who can sign in, by name. */
        val PEOPLE = mapOf("anna" to "emp-101", "noor" to "emp-102")
        private val CLOCKS_DIFFER = Duration.ofMinutes(5)

        /** What a customer has unless your server sets `maxClockDelayHours`. */
        private val LONGEST_DELAY = Duration.ofHours(72)
        private val CITY: ZoneId = ZoneId.of("Europe/Stockholm")
    }
}
