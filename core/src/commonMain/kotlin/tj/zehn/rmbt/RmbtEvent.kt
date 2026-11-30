package tj.zehn.rmbt

/**
 * What a running test reports, in this order: [Server] once the Control Server has picked the measurement server,
 * a [Phase] at the start of each step, a [Ping] after each ping, [Progress] while data is transferred, and
 * [Finished] or [Failed] at the end.
 */
sealed interface RmbtEvent {
    data class Phase(val phase: TestPhase) : RmbtEvent

    /** The measurement server, e.g. "Tojiktelecom (Dushanbe)"; the result's [RmbtResult.serverName]. Since 0.2.0. */
    data class Server(val name: String) : RmbtEvent

    /**
     * After each ping of [TestPhase.PING]: [fraction] of the pings done (0..1], and the median of the pings so far
     * in ms, which is the result's [RmbtResult.pingMs] once all are done. Since 0.2.0.
     */
    data class Ping(val fraction: Double, val medianMs: Double) : RmbtEvent

    data class Progress(val phase: TestPhase, val fraction: Double, val mbps: Double) : RmbtEvent
    data class Finished(val result: RmbtResult) : RmbtEvent
    data class Failed(val error: Throwable) : RmbtEvent
}
