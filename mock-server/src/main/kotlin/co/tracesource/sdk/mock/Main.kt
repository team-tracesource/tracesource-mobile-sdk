package co.tracesource.sdk.mock

fun main(args: Array<String>) {
    val server = MockServer(port = args.firstOrNull()?.toInt() ?: 8787)
    println("Mock API:      ${server.apiAddress}")
    println("Token address: ${server.address}/partner/token?customerId=hotel-12&userId=emp-101")
    println("TraceSight:    box-a at hotel-12. It inspects nothing: the item id test-pass, test-fail, test-review or test-retake gives that result.")
    println("People: emp-101 and emp-102 at hotel-12. Anyone else has an empty schedule.")
}
