package tj.zehn.rmbt.control

import tj.zehn.rmbt.RmbtLocation
import tj.zehn.rmbt.measure.Sample
import tj.zehn.rmbt.run.Measurement

internal object ResultMapper {
    private const val DETAIL_INTERVAL_NANOS = 100_000_000L
    private const val NANOS_PER_MILLI = 1_000_000L

    fun map(
        measurement: Measurement,
        ticket: TestTicket.Parsed,
        clientUuid: String,
        info: ClientInfo,
        networkType: Int,
        timeMillis: Long,
        tag: String? = null,
        locations: List<RmbtLocation> = emptyList(),
        requestedMillis: Long = timeMillis,
        radio: List<RadioSample> = emptyList(),
    ): ResultRequest {
        val firstPing = measurement.pings.minOfOrNull { it.startNanos } ?: 0
        val operators = RadioMapper.operators(radio, networkType)
        return ResultRequest(
            platform = info.platform,
            clientUuid = clientUuid,
            language = info.language,
            time = timeMillis,
            testToken = ticket.token,
            portRemote = ticket.port,
            bytesDownload = measurement.download.bytes.toLong(),
            bytesUpload = measurement.upload.bytes.toLong(),
            totalBytesDownload = measurement.downloadSamples.totalBytes(),
            totalBytesUpload = measurement.uploadSamples.totalBytes(),
            encryption = if (ticket.encrypted) "TLS" else null,
            nsecDownload = measurement.download.nanos,
            nsecUpload = measurement.upload.nanos,
            threads = measurement.threads,
            threadsUpload = measurement.threads,
            speedDownloadKbps = (measurement.download.bitsPerSecond / 1000).toLong(),
            speedUploadKbps = (measurement.upload.bitsPerSecond / 1000).toLong(),
            pingShortestNanos = measurement.pings.minOfOrNull { it.clientNanos } ?: 0,
            networkType = networkType,
            pings = measurement.pings.map { PingBody(it.clientNanos, it.serverNanos, it.startNanos - firstPing) },
            speedDetail = details("download", measurement.downloadSamples) + details("upload", measurement.uploadSamples),
            tag = tag,
            geoLocations = geoLocations(locations, requestedMillis),
            model = info.model?.takeIf(String::isNotBlank),
            device = info.device?.takeIf(String::isNotBlank),
            product = info.product?.takeIf(String::isNotBlank),
            osVersion = info.osVersion?.takeIf(String::isNotBlank),
            apiLevel = info.apiLevel?.takeIf(String::isNotBlank),
            radioInfo = RadioMapper.radioInfo(radio, networkType, requestedMillis),
            networkOperator = operators?.networkOperator,
            networkOperatorName = operators?.networkOperatorName,
            simOperator = operators?.simOperator,
            simOperatorName = operators?.simOperatorName,
        )
    }

    /** The test's fixes once each, oldest first (the server keeps the last); null without one. */
    fun geoLocations(locations: List<RmbtLocation>, requestedMillis: Long): List<GeoLocationBody>? =
        locations.filter { it.isValid }.distinct().sortedBy { it.timeMillis }.map {
            GeoLocationBody(
                latitude = it.latitude,
                longitude = it.longitude,
                tstamp = it.timeMillis,
                timeNs = (it.timeMillis - requestedMillis).coerceAtLeast(0) * NANOS_PER_MILLI,
                accuracy = it.accuracy,
                altitude = it.altitude,
                bearing = it.bearing,
                speed = it.speed,
                provider = it.provider,
                mock = it.mock,
            )
        }.ifEmpty { null }

    /** `location` of `/testRequest`; null for a fix the server can't place. */
    fun testRequestLocation(location: RmbtLocation?): TestRequestLocation? = location?.takeIf { it.isValid }?.let {
        TestRequestLocation(
            lat = it.latitude,
            long = it.longitude,
            time = it.timeMillis,
            accuracy = it.accuracy,
            altitude = it.altitude,
            bearing = it.bearing,
            speed = it.speed,
            provider = it.provider,
        )
    }

    private fun List<List<Sample>>.totalBytes() = sumOf { it.lastOrNull()?.bytes ?: 0 }

    private fun details(direction: String, threads: List<List<Sample>>) = threads.flatMapIndexed { thread, samples ->
        coarse(samples).map { SpeedBody(direction, thread, it.nanos, it.bytes) }
    }

    private fun coarse(samples: List<Sample>): List<Sample> {
        val kept = samples.distinctBy { it.nanos / DETAIL_INTERVAL_NANOS }
        val last = samples.lastOrNull() ?: return kept
        return if (kept.last() == last) kept else kept + last
    }
}
