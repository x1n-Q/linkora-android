package top.linkora.mobile.runtime

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.net.Uri
import android.os.IBinder
import android.os.ParcelFileDescriptor
import androidx.core.content.FileProvider
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import top.linkora.module.contract.ILinkoraRuntime
import top.linkora.module.contract.LinkoraModuleWire
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Exercises an imported JAR inside the independent OpenJDK runtime app. */
class OpenJdkRuntimeDeviceTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val args get() = InstrumentationRegistry.getArguments()
    private val runtimePackage get() = args.getString("runtime-package").orEmpty()

    @Test
    fun importedJarRunsStopsAndRemainsAvailableAfterRuntimeRestart() {
        assumeTrue(args.getString("runtime-id") == "top.linkora.runtime.openjdk")
        assertEquals("top.linkora.runtime.openjdk.qa", runtimePackage)
        openRuntimeActivity()

        val fixtureDir = File(requireNotNull(context.getExternalFilesDir(null)), "Download/runtime-packs")
        assertTrue(fixtureDir.mkdirs() || fixtureDir.isDirectory)
        val fixture = File(fixtureDir, "openjdk-device-test.jar")
        writeFixtureJar(fixture)
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.runtime-files", fixture)
        context.grantUriPermission(runtimePackage, uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)

        try {
            val launch = Intent("top.linkora.runtime.openjdk.RUN_JAR")
                .setClassName(runtimePackage, "top.linkora.runtime.openjdk.OpenJdkRuntimeService")
                .setData(uri)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            context.startForegroundService(launch)

            var storedId = ""
            withRuntime { runtime ->
                val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(90)
                var state = emptyMap<String, String>()
                var output = ""
                while (System.nanoTime() < deadline && !output.contains(FIXTURE_OUTPUT)) {
                    state = LinkoraModuleWire.decode(runtime.status(""))
                    output = LinkoraModuleWire.decode(
                        runtime.execute(LinkoraModuleWire.encode(mapOf("action" to "logs"))),
                    )["output"].orEmpty()
                    if (!output.contains(FIXTURE_OUTPUT)) Thread.sleep(500)
                }
                assertTrue("Java fixture did not run; status=$state output=$output", output.contains(FIXTURE_OUTPUT))
                assertEquals("512", state["heapLimitMiB"])
                storedId = requireNotNull(state["jarId"])
                assertTrue("Runtime did not report the Java process", state["status"] == "running" || state["exitCode"] == "0")
                val stop = LinkoraModuleWire.decode(
                    runtime.execute(LinkoraModuleWire.encode(mapOf("action" to "stop"))),
                )
                assertEquals("true", stop["stopped"])
            }

            shell("am force-stop --user current $runtimePackage")
            openRuntimeActivity()
            withRuntime { runtime ->
                val listing = LinkoraModuleWire.decode(
                    runtime.execute(LinkoraModuleWire.encode(mapOf("action" to "list"))),
                )
                assertEquals("ok", listing["status"])
                assertTrue("Imported JAR was not retained in the runtime's private store", listing["jars"].orEmpty().contains(storedId))
                val restarted = LinkoraModuleWire.decode(
                    runtime.execute(LinkoraModuleWire.encode(mapOf("action" to "run", "jarId" to storedId))),
                )
                assertEquals("starting", restarted["status"])
                val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20)
                var running = false
                while (System.nanoTime() < deadline && !running) {
                    running = LinkoraModuleWire.decode(runtime.status(""))["status"] == "running"
                    if (!running) Thread.sleep(250)
                }
                assertTrue("Persisted JAR could not be started after provider process restart", running)
                assertEquals("true", LinkoraModuleWire.decode(
                    runtime.execute(LinkoraModuleWire.encode(mapOf("action" to "stop"))),
                )["stopped"])
            }
        } finally {
            runCatching { context.revokeUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
            fixture.delete()
        }
    }

    private fun openRuntimeActivity() {
        val serviceIntent = Intent("top.linkora.runtime.v2.BIND")
        val services = if (android.os.Build.VERSION.SDK_INT >= 33) {
            context.packageManager.queryIntentServices(
                serviceIntent,
                android.content.pm.PackageManager.ResolveInfoFlags.of(
                    android.content.pm.PackageManager.GET_META_DATA.toLong(),
                ),
            )
        } else {
            @Suppress("DEPRECATION")
            context.packageManager.queryIntentServices(
                serviceIntent,
                android.content.pm.PackageManager.GET_META_DATA,
            )
        }
        val service = services.firstOrNull { it.serviceInfo.packageName == runtimePackage }?.serviceInfo
        assertNotNull("OpenJDK runtime service was not discoverable", service)
        val openAction = requireNotNull(service).metaData?.getString("top.linkora.provider.OPEN_ACTION").orEmpty()
        assertTrue("OpenJDK runtime does not advertise a user activation action", openAction.isNotBlank())
        context.startActivity(Intent(openAction).setPackage(runtimePackage).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        Thread.sleep(750)
    }

    private fun <T> withRuntime(block: (ILinkoraRuntime) -> T): T {
        val connected = CountDownLatch(1)
        var binder: ILinkoraRuntime? = null
        val connection = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
                binder = service?.let { ILinkoraRuntime.Stub.asInterface(it) }
                connected.countDown()
            }

            override fun onServiceDisconnected(name: ComponentName?) {
                binder = null
            }
        }
        val intent = Intent("top.linkora.runtime.v2.BIND").setPackage(runtimePackage)
        assertTrue("Could not bind OpenJDK provider", context.bindService(intent, connection, Context.BIND_AUTO_CREATE))
        try {
            assertTrue("OpenJDK provider did not connect", connected.await(15, TimeUnit.SECONDS))
            return block(requireNotNull(binder))
        } finally {
            context.unbindService(connection)
        }
    }

    private fun shell(command: String) {
        instrumentation.uiAutomation.executeShellCommand(command).use { descriptor ->
            ParcelFileDescriptor.AutoCloseInputStream(descriptor).use { it.readBytes() }
        }
    }

    private fun writeFixtureJar(destination: File) {
        val classBytes = fixtureClassBytes()
        ZipOutputStream(destination.outputStream().buffered()).use { zip ->
            zip.putNextEntry(ZipEntry("META-INF/MANIFEST.MF"))
            zip.write("Manifest-Version: 1.0\r\nMain-Class: Main\r\n\r\n".toByteArray(Charsets.US_ASCII))
            zip.closeEntry()
            zip.putNextEntry(ZipEntry("Main.class"))
            zip.write(classBytes)
            zip.closeEntry()
        }
    }

    private fun fixtureClassBytes(): ByteArray {
        val bytes = ByteArrayOutputStream()
        DataOutputStream(bytes).use { out ->
            out.writeInt(0xCAFEBABE.toInt())
            out.writeShort(0)
            out.writeShort(61)
            out.writeShort(34)
            utf8(out, "java/lang/Object")                       // 1
            clazz(out, 1)                                      // 2
            utf8(out, "<init>")                                // 3
            utf8(out, "()V")                                   // 4
            utf8(out, "Code")                                  // 5
            nameAndType(out, 3, 4)                             // 6
            memberRef(out, 10, 2, 6)                           // 7
            utf8(out, "Main")                                  // 8
            clazz(out, 8)                                      // 9
            utf8(out, "main")                                  // 10
            utf8(out, "([Ljava/lang/String;)V")                // 11
            utf8(out, "java/lang/System")                      // 12
            clazz(out, 12)                                     // 13
            utf8(out, "out")                                   // 14
            utf8(out, "Ljava/io/PrintStream;")                  // 15
            nameAndType(out, 14, 15)                           // 16
            memberRef(out, 9, 13, 16)                          // 17
            utf8(out, "println")                               // 18
            utf8(out, "(Ljava/lang/String;)V")                  // 19
            utf8(out, "java/io/PrintStream")                   // 20
            clazz(out, 20)                                     // 21
            nameAndType(out, 18, 19)                           // 22
            memberRef(out, 10, 21, 22)                         // 23
            utf8(out, FIXTURE_OUTPUT)                          // 24
            out.writeByte(8); out.writeShort(24)                // 25 String
            utf8(out, "java/lang/Thread")                      // 26
            clazz(out, 26)                                     // 27
            utf8(out, "sleep")                                 // 28
            utf8(out, "(J)V")                                  // 29
            nameAndType(out, 28, 29)                           // 30
            memberRef(out, 10, 27, 30)                         // 31
            out.writeByte(5); out.writeLong(30_000L)            // 32 Long, uses slot 33

            out.writeShort(0x0021)
            out.writeShort(9)
            out.writeShort(2)
            out.writeShort(0)
            out.writeShort(0)
            out.writeShort(2)
            method(out, 0x0001, 3, 4, byteArrayOf(0x2a, 0xb7.toByte(), 0, 7, 0xb1.toByte()), 1, 1)
            method(out, 0x0009, 10, 11, byteArrayOf(
                0xb2.toByte(), 0, 17,
                0x12, 25,
                0xb6.toByte(), 0, 23,
                0x14, 0, 32,
                0xb8.toByte(), 0, 31,
                0xb1.toByte(),
            ), 2, 1)
            out.writeShort(0)
        }
        return bytes.toByteArray()
    }

    private fun utf8(out: DataOutputStream, value: String) {
        out.writeByte(1)
        out.writeUTF(value)
    }

    private fun clazz(out: DataOutputStream, nameIndex: Int) {
        out.writeByte(7)
        out.writeShort(nameIndex)
    }

    private fun nameAndType(out: DataOutputStream, nameIndex: Int, descriptorIndex: Int) {
        out.writeByte(12)
        out.writeShort(nameIndex)
        out.writeShort(descriptorIndex)
    }

    private fun memberRef(out: DataOutputStream, tag: Int, classIndex: Int, nameAndTypeIndex: Int) {
        out.writeByte(tag)
        out.writeShort(classIndex)
        out.writeShort(nameAndTypeIndex)
    }

    private fun method(
        out: DataOutputStream,
        access: Int,
        nameIndex: Int,
        descriptorIndex: Int,
        code: ByteArray,
        maxStack: Int,
        maxLocals: Int,
    ) {
        out.writeShort(access)
        out.writeShort(nameIndex)
        out.writeShort(descriptorIndex)
        out.writeShort(1)
        out.writeShort(5)
        out.writeInt(12 + code.size)
        out.writeShort(maxStack)
        out.writeShort(maxLocals)
        out.writeInt(code.size)
        out.write(code)
        out.writeShort(0)
        out.writeShort(0)
    }

    companion object {
        private const val FIXTURE_OUTPUT = "openjdk-device-fixture-ok"
    }
}
