package app.pwhs.blockads.data.geoip

/**
 * How a remote source has to be turned into the app's 10-byte record database.
 */
internal enum class GeoIpFormat { BIN_GZIP, BIN_RAW, CSV }

/**
 * One place a GeoIP database can come from, in the order the chain will try them.
 *
 * @param checksumUrl published SHA-256 of the raw downloaded file, if the provider has one.
 * @param attribution required credit text when the data is shown in the UI (CC BY / CC BY-SA sources).
 */
internal data class GeoIpSource(
    val id: String,
    val url: String,
    val format: GeoIpFormat,
    val checksumUrl: String? = null,
    val license: String,
    val attribution: String? = null
)

internal object GeoIpSources {

    private const val RELEASE_BASE =
        "https://github.com/pass-with-high-score/blockads-android/releases/download/geoip-database"
    private const val SAPICS_BASE = "https://github.com/sapics/ip-location-db/releases/download"

    val releaseGzip = GeoIpSource(
        id = "release-gzip",
        url = "$RELEASE_BASE/geoip_ipv4.bin.gz",
        format = GeoIpFormat.BIN_GZIP,
        checksumUrl = "$RELEASE_BASE/geoip_ipv4.bin.gz.sha256",
        license = "MIT"
    )

    val releaseRaw = GeoIpSource(
        id = "release-raw",
        url = "$RELEASE_BASE/geoip_ipv4.bin",
        format = GeoIpFormat.BIN_RAW,
        checksumUrl = "$RELEASE_BASE/geoip_ipv4.bin.sha256",
        license = "MIT"
    )

    // sapics publishes MMDB and CSV only; the CSV feeds are what the app can convert on device.
    val sapicsUserCountry = GeoIpSource(
        id = "sapics-user-country",
        url = "$SAPICS_BASE/latest/user-country-ipv4-num.csv",
        format = GeoIpFormat.CSV,
        checksumUrl = "$SAPICS_BASE/checksum/user-country-ipv4-num.csv.sha256",
        license = "PDDL 1.0"
    )

    val sapicsDbipCountry = GeoIpSource(
        id = "sapics-dbip-country",
        url = "$SAPICS_BASE/latest/dbip-country-ipv4-num.csv",
        format = GeoIpFormat.CSV,
        checksumUrl = "$SAPICS_BASE/checksum/dbip-country-ipv4-num.csv.sha256",
        license = "CC BY 4.0",
        attribution = "IP Geolocation by DB-IP"
    )

    /**
     * Ordered fallbacks. The CSV feeds are multi-megabyte, so callers that update in the
     * background disable them and only the user-facing update walks the whole chain.
     */
    fun defaultChain(includeCsvSources: Boolean): List<GeoIpSource> = buildList {
        add(releaseGzip)
        add(releaseRaw)
        if (includeCsvSources) {
            add(sapicsUserCountry)
            add(sapicsDbipCountry)
        }
    }

    /** DB-IP data is CC BY 4.0: the credit must be visible whenever it is the active database. */
    fun requiresDbipCredit(sourceId: String?): Boolean = sourceId == sapicsDbipCountry.id

    fun custom(url: String) = GeoIpSource(
        id = "custom-url",
        url = url,
        format = when {
            url.endsWith(".csv", ignoreCase = true) || url.endsWith(".csv.gz", ignoreCase = true) -> GeoIpFormat.CSV
            url.endsWith(".gz", ignoreCase = true) -> GeoIpFormat.BIN_GZIP
            else -> GeoIpFormat.BIN_RAW
        },
        license = "user-supplied"
    )
}
