package tj.zehn.rmbt

/**
 * What a running test reports, in this order: [Server] once the Control Server has picked the measurement server,
 * a [Phase] at the start of each step, a [Ping] after each ping, [Progress] while data is transferred, and
 * [Finished] or [Failed] at the end.
 */
sealed interface RmbtEvent {
    data class Phase(val phase: TestPhase) : RmbtEvent

    /**
     * The measurement server, e.g. "Tojiktelecom (Dushanbe)"; the result's [RmbtResult.serverName]. Since 0.2.0.
     * [provider] is the operator/ISP the Control Server resolved from the client's IP, e.g. "Tcell", or null when it
     * doesn't know it; the result's [RmbtResult.provider]. iOS doesn't tell apps the carrier name (since iOS 16.4),
     * so this is the only operator name there. [provider] since 0.3.0.
     */
    data class Server(val name: String, val provider: String? = null) : RmbtEvent

    /**
     * After each ping of [TestPhase.PING]: [fraction] of the pings done (0..1], and the median of the pings so far
     * in ms, which is the result's [RmbtResult.pingMs] once all are done. Since 0.2.0.
     */
    data class Ping(val fraction: Double, val medianMs: Double) : RmbtEvent

    data class Progress(val phase: TestPhase, val fraction: Double, val mbps: Double) : RmbtEvent
    data class Finished(val result: RmbtResult) : RmbtEvent
    data class Failed(val error: Throwable) : RmbtEvent
}
