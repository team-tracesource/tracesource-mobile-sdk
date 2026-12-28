import Foundation
import TraceSourceScheduling

/// Times and days in the phone's language and its 12 or 24 hour setting.
struct ShiftFormat {
    var locale = Locale.autoupdatingCurrent
    var phoneZone = TimeZone.autoupdatingCurrent

    func range(_ shift: Shift) -> String {
        "\(text(shift.startsAt, "jmm", shift.timeZone)) – \(text(shift.endsAt, "jmm", shift.timeZone))"
    }

    /// For things that happened on this phone, such as saving the copy.
    func phoneTime(_ date: Date) -> String {
        let isToday = CalendarDay(date, in: phoneZone) == CalendarDay(Date(), in: phoneZone)
        return text(date, isToday ? "jmm" : "EEEjmm", phoneZone)
    }

    func day(of shift: Shift, _ texts: MyShiftsTexts) -> String {
        // Today where the work is, not where the phone is.
        var calendar = Calendar(identifier: .gregorian)
        calendar.timeZone = shift.timeZone
        if calendar.isDateInToday(shift.startsAt) { return texts.today }
        if calendar.isDateInTomorrow(shift.startsAt) { return texts.tomorrow }
        let day = text(shift.startsAt, "EEEEdMMMM", shift.timeZone)
        return day.prefix(1).capitalized(with: locale) + day.dropFirst()
    }

    func hours(_ duration: TimeInterval) -> String {
        (duration / 3600).formatted(.number.precision(.fractionLength(0...2)).locale(locale))
    }

    /// The site's city, only when its clock differs from this phone's.
    func otherZone(_ shift: Shift) -> String? {
        guard shift.timeZone.secondsFromGMT(for: shift.startsAt) != phoneZone.secondsFromGMT(for: shift.startsAt) else {
            return nil
        }
        return shift.timeZone.identifier.split(separator: "/").last.map { $0.replacingOccurrences(of: "_", with: " ") }
    }

    private func text(_ date: Date, _ parts: String, _ zone: TimeZone) -> String {
        let formatter = DateFormatter()
        formatter.locale = locale
        formatter.timeZone = zone
        formatter.setLocalizedDateFormatFromTemplate(parts)
        return formatter.string(from: date)
    }
}
