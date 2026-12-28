package co.tracesource.sdk.mock

fun main(args: Array<String>) {
    val server = MockServer(port = args.firstOrNull()?.toInt() ?: 8787)
    println("Mock API:      ${server.apiAddress}")
    println("Your server:   ${server.address}/partner. Post {\"name\":\"anna\"} to /sign-in, then send that session, and nothing else, to /token.")
    println("People:        ${Staff.PEOPLE.keys.joinToString(" and ")} at ${Staff.HOTEL}. Anyone else has an empty schedule.")
    println("TraceSight:    ${Sight.PRODUCT}. It inspects nothing: the item id test-pass, test-fail or test-retake gives that result, any other a review.")
}
