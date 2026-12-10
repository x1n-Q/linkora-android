package top.linkora.mobile.runtime

import android.content.Context
import top.linkora.mobile.BuildConfig

object RuntimePacks {
    private const val RELEASE_SIGNER_SHA256 =
        "30938a07ba42ca042033a78ac75f1730a5463d780e3d9a9119a762fa540c222d"
    private const val SQLITE_REPRODUCIBLE_NATIVE_SHA256 =
        "6b2ba67d0e9ea8171ceefecab2a894c712a4954781cc7a53f0a6bb0b80254c5e"

    val Node = RuntimePackSpec(
        id = "node",
        displayName = "Node.js Runtime Pack",
        packageName = "top.linkora.runtime.node",
        protocolVersion = 1,
        runtimeVersion = "24.22.1",
        executableName = "libnode_runtime.so",
        supportedAbis = setOf("arm64-v8a"),
        trustedSignerSha256 = setOf(RELEASE_SIGNER_SHA256),
        nativeLibraryHashes = mapOf(
            "libnode_runtime.so" to
                "c03a6a63832dc27dec14d6879a194242c7f2142301471c18d67354fe137d2b6a",
            "libc++_shared.so" to
                "cd61762848882a16c8244c964a6f396c0caa0b440588a210ce9cc4ab0e6d9f0c",
        ),
        assetHashes = mapOf(
            "node/npm.zip" to
                "e8e8c951a85400bc5706564197dfbf4f1682b52dcc3cba1731041d6b5f49424e",
        ),
        dexHashes = mapOf(
            "classes.dex" to
                "7443a812570a2e08fc6c38d3259d4d34b7d8a347b49c07617038b398b1e47a9a",
        ),
    )

    val Php = RuntimePackSpec(
        id = "php",
        displayName = "PHP Runtime Pack",
        packageName = "top.linkora.runtime.php",
        protocolVersion = 1,
        runtimeVersion = "8.4.27",
        executableName = "libphp_runtime.so",
        supportedAbis = setOf("arm64-v8a"),
        trustedSignerSha256 = setOf(RELEASE_SIGNER_SHA256),
        nativeLibraryHashes = mapOf(
            "libphp_runtime.so" to
                "6162e6cd7850c0eee23837859d2240a4649b398c8263cfbb19984a375e0b8576",
        ),
        dexHashes = mapOf(
            "classes.dex" to
                "d650e7262a5acb4905a29299550b8b77e61a6188ddc061bcf3b372dd3cb54698",
        ),
    )

    val MariaDb = RuntimePackSpec(
        id = "mariadb",
        displayName = "MariaDB Runtime Pack",
        packageName = "top.linkora.runtime.mariadb",
        protocolVersion = 1,
        runtimeVersion = "13.0.2",
        executableName = "libmariadbd_runtime.so",
        supportedAbis = setOf("arm64-v8a"),
        trustedSignerSha256 = setOf(RELEASE_SIGNER_SHA256),
        nativeLibraryHashes = mapOf(
            "libmariadbd_runtime.so" to
                "2f222e39293fba966e11421adfa1b854e55af9179673d3fb76dc22313a56e4d8",
            "libandroid-support.so" to
                "b85cf4366fa2f2babbba65919aaaeaddd9d06c8f760e94d926e1de473f975b76",
            "libpcre2-8.so" to
                "c377920ae65a2459379855f436d0fa794840e87f04102696998336b7134727b7",
            "libcrypt.so" to
                "2eb51887ee32c148a215dd58f823ee0d0f6967d11c0a2a2763e9a9f69867fcf8",
            "liblinkora_z.so" to
                "bb7a5d47358e499dc9a384a23637a10e6ae4e2d95916f3d75e2064fcf859713d",
            "liblinkora_ssl.so" to
                "69eab05c3df398558e6956e2b367d274195b85874bfd4efa468d1f6e804ecc58",
            "liblinkora_crypto.so" to
                "2234d1756cd56345d220e0a2312efdc811ca1e1b4c3eed26f3cd762570e7e6a9",
            "libc++_shared.so" to
                "3fa975c388ee7407f75a562f8a157f3b329ccbea56d34511a30becfa19dd665a",
        ),
        assetHashes = mapOf(
            "mariadb/share.zip" to
                "5a2910048432b47ae6788a12d965a0788a4b9f011089491833b4c17e04130290",
        ),
        dexHashes = mapOf(
            "classes.dex" to
                "2efbbbe48e3e8158f653d737dcf863887531f7928b70cb17b415a10e714c69bc",
        ),
    )

    val Sqlite = RuntimePackSpec(
        id = "sqlite",
        displayName = "SQLite",
        packageName = "top.linkora.runtime.sqlite",
        protocolVersion = 1,
        runtimeVersion = "3.54.1",
        executableName = "libsqlite3_runtime.so",
        supportedAbis = setOf("arm64-v8a"),
        trustedSignerSha256 = buildSet {
            add(RELEASE_SIGNER_SHA256)
            if (BuildConfig.DEBUG && BuildConfig.SQLITE_QA_SIGNER_SHA256.isNotBlank()) {
                add(BuildConfig.SQLITE_QA_SIGNER_SHA256)
            }
        },
        nativeLibraryHashes = mapOf(
            "libsqlite3_runtime.so" to if (BuildConfig.DEBUG && BuildConfig.SQLITE_QA_NATIVE_SHA256.isNotBlank()) {
                BuildConfig.SQLITE_QA_NATIVE_SHA256
            } else {
                SQLITE_REPRODUCIBLE_NATIVE_SHA256
            },
        ),
        dexHashes = if (BuildConfig.DEBUG) {
            mapOf(
                "classes.dex" to
                    "5a130aa247aedfcdb4f565418c20b3dd5d6f64a1288374652d4b7ed7084e9d70",
                "classes2.dex" to
                    "01b46268c1bd1fae918452fff54f867035d34a45636b1518499070e15e2395be",
            )
        } else {
            mapOf(
                "classes.dex" to
                    "c5c6ba665d3388cc20aa8159bfef4bb7dcd0b9a34f27fe235595278c964f62ef",
            )
        },
    )

    private const val VALKEY_QA_SIGNER_SHA256 =
        "a892cfeaaf6c5e2cdf1f80d4d522af3364fb23985d5bf456400ad9aa1a2c8ea2"
    private const val VALKEY_REPRODUCIBLE_NATIVE_SHA256 =
        "b3e86cef3c0cdfb33a3f1f0cbe451c683bd4ecf0e61daf555af21e939d1dc523"

    val Valkey = RuntimePackSpec(
        id = "valkey",
        displayName = "Valkey",
        packageName = "top.linkora.runtime.valkey",
        protocolVersion = 1,
        runtimeVersion = "9.2.1",
        executableName = "libvalkey_runtime.so",
        supportedAbis = setOf("arm64-v8a"),
        trustedSignerSha256 = buildSet {
            add(RELEASE_SIGNER_SHA256)
            if (BuildConfig.DEBUG) {
                add(VALKEY_QA_SIGNER_SHA256)
                if (BuildConfig.SQLITE_QA_SIGNER_SHA256.isNotBlank()) {
                    add(BuildConfig.SQLITE_QA_SIGNER_SHA256)
                }
            }
        },
        nativeLibraryHashes = mapOf(
            "libvalkey_runtime.so" to VALKEY_REPRODUCIBLE_NATIVE_SHA256,
        ),
        dexHashes = if (BuildConfig.DEBUG) {
            mapOf(
                "classes.dex" to
                    "28d97b2b6f178de78329532d4e4a2bd66c85c89e0263c9ee95121c52f93bca24",
                "classes2.dex" to
                    "01b46268c1bd1fae918452fff54f867035d34a45636b1518499070e15e2395be",
            )
        } else {
            mapOf(
                "classes.dex" to
                    "920c164975136fe9d673ce37412bb9b916c76c9395d8790a30af8416ac7890a8",
            )
        },
    )

    private const val NGINX_REPRODUCIBLE_NATIVE_SHA256 =
        "dbca34b73d3641b00fa534e7933a67ffcf4230f1021a4f8e1aeb09ea493796f2"

    val Nginx = RuntimePackSpec(
        id = "nginx",
        displayName = "Nginx",
        packageName = "top.linkora.runtime.nginx",
        protocolVersion = 1,
        runtimeVersion = "1.30.8",
        executableName = "libnginx_runtime.so",
        supportedAbis = setOf("arm64-v8a"),
        trustedSignerSha256 = buildSet {
            add(RELEASE_SIGNER_SHA256)
            if (BuildConfig.DEBUG) {
                add(VALKEY_QA_SIGNER_SHA256)
                if (BuildConfig.SQLITE_QA_SIGNER_SHA256.isNotBlank()) {
                    add(BuildConfig.SQLITE_QA_SIGNER_SHA256)
                }
            }
        },
        nativeLibraryHashes = mapOf(
            "libnginx_runtime.so" to NGINX_REPRODUCIBLE_NATIVE_SHA256,
        ),
        dexHashes = if (BuildConfig.DEBUG) {
            mapOf(
                "classes.dex" to
                    "893f7a79333faf27ddb223b70ee2c6db66d9d10c423571b10efa8c55ae892fea",
                "classes2.dex" to
                    "01b46268c1bd1fae918452fff54f867035d34a45636b1518499070e15e2395be",
            )
        } else {
            mapOf(
                "classes.dex" to
                    "b72f8090ad498a4b48262924332bd1b45c6e0fe4f810cbee39dfedf247a0b871",
            )
        },
    )

    val Connector = RuntimePackSpec(
        id = "connector",
        displayName = "Linkora Connector Pack",
        packageName = "top.linkora.runtime.connector",
        protocolVersion = 1,
        runtimeVersion = "2026.10.4",
        executableName = "libcloudflared.so",
        supportedAbis = setOf("arm64-v8a"),
        trustedSignerSha256 = setOf(RELEASE_SIGNER_SHA256),
        nativeLibraryHashes = mapOf(
            "libcloudflared.so" to
                "218a64c6c09cdb0cb9c751cde31b976c0a1c4db9fd6d6d512c4ef96f374840e1",
        ),
        dexHashes = mapOf(
            "classes.dex" to
                "29a6fb09414e615658b72b739d190f5a97e1fa82fddd8c7423b40bb841bc175f",
        ),
    )

    fun inspectNode(context: Context): RuntimePackInspection =
        RuntimePackManager(context).inspect(Node)

    fun inspectPhp(context: Context): RuntimePackInspection =
        RuntimePackManager(context).inspect(Php)

    fun inspectMariaDb(context: Context): RuntimePackInspection =
        RuntimePackManager(context).inspect(MariaDb)

    fun inspectSqlite(context: Context): RuntimePackInspection =
        RuntimePackManager(context).inspect(Sqlite)

    fun inspectValkey(context: Context): RuntimePackInspection =
        RuntimePackManager(context).inspect(Valkey)

    fun inspectNginx(context: Context): RuntimePackInspection =
        RuntimePackManager(context).inspect(Nginx)

    fun inspectConnector(context: Context): RuntimePackInspection =
        RuntimePackManager(context).inspect(Connector)
}
