package com.andmx

import android.content.Context
import android.content.ContextWrapper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.andmx.agent.ShellTool
import com.andmx.exec.ProcessSpec
import com.andmx.exec.alpine.AlpineEnvironment
import com.andmx.exec.alpine.AlpineVm
import com.andmx.workspace.GitBaseline
import com.andmx.workspace.ProjectManager
import com.andmx.workspace.WorkspaceAccess
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.file.Files
import java.util.concurrent.TimeUnit
import org.andmx.runtime.LinuxRuntime
import org.junit.Assert.assertThrows

@RunWith(AndroidJUnit4::class)
class AlpineRuntimeTest {
    @Test
    fun updatingBootAssetsPreservesExistingDiskAndRejectsDamagedDisk() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        assumeTrue(LinuxRuntime(app).isAvailable)
        val scratch = Files.createTempDirectory(app.cacheDir.toPath(), "alpine-upgrade-").toFile()
        val runtime = LinuxRuntime(object : ContextWrapper(app) {
            override fun getApplicationContext(): Context = this
            override fun getFilesDir(): File = scratch
        })
        try {
            assertEquals("first-install", runtime.preflight().mode)
            assertFalse(scratch.walkTopDown().any { it.name == "alpine.ext4" })
            assertEquals("first-install", runtime.prepare {})
            val disk = scratch.walkTopDown().single { it.name == "alpine.ext4" }
            val version = File(disk.parentFile, "boot.version")
            val offset = 64L * 1024 * 1024
            RandomAccessFile(disk, "rw").use { it.seek(offset); it.writeUTF("retained project data") }
            version.writeText("previous")
            assertEquals("boot-update", runtime.prepare {})
            RandomAccessFile(disk, "r").use { it.seek(offset); assertEquals("retained project data", it.readUTF()) }
            assertEquals("cold", runtime.prepare {})
            val journal = File(disk.parentFile, "upgrade.pending")
            journal.writeText(version.readText())
            version.delete()
            File(disk.parentFile, "initramfs").writeText("truncated")
            assertEquals("recovery", runtime.preflight().mode)
            assertTrue(journal.exists())
            assertEquals("recovery", runtime.prepare {})
            assertFalse(journal.exists())
            RandomAccessFile(disk, "r").use { it.seek(offset); assertEquals("retained project data", it.readUTF()) }
            val system = File(disk.parentFile, "system.version")
            val original = system.readText()
            system.writeText("9.0.0")
            assertThrows(IOException::class.java) { runtime.preflight() }
            assertThrows(IOException::class.java) { runtime.prepare {} }
            system.writeText(original)
            val format = File(disk.parentFile, "disk.version")
            format.writeText("2")
            assertThrows(IOException::class.java) { runtime.prepare {} }
            assertEquals("2", format.readText())
            format.writeText("1")
            val kernel = File(disk.parentFile, "vmlinuz")
            kernel.writeText("corrupt kernel")
            assertEquals("boot-update", runtime.prepare {})
            assertTrue(kernel.length() > 1024)
            RandomAccessFile(disk, "rw").use { it.seek(1080); it.writeShort(0) }
            assertThrows(IOException::class.java) { runtime.prepare {} }
            disk.writeText("incomplete disk")
            assertThrows(IOException::class.java) { runtime.prepare {} }
            assertEquals("incomplete disk", disk.readText())
        } finally {
            scratch.deleteRecursively()
        }
    }

    @Test
    fun offlineCheckCompletes() {
        val vm = AlpineVm.get(InstrumentationRegistry.getInstrumentation().targetContext)
        assumeTrue(vm.isAvailable)
        assertTrue(vm.checkOffline().contains("成功"))
    }

    @Test
    fun embeddedAlpineStartsOfflineAndSharesTheProjectWithShellAndTerminal() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val vm = AlpineVm.get(context)
        assumeTrue(vm.isAvailable)
        val workspaceParent = InstrumentationRegistry.getArguments().getString("alpineWorkspaceParent")
            ?.let(::File) ?: context.cacheDir
        val workspace = Files.createTempDirectory(workspaceParent.toPath(), "alpine-project-").toFile()
        val projects = ProjectManager(context)
        val access = WorkspaceAccess(context)
        projects.selectProject(workspace.path)
        try {
            val gitDir = File(workspace, ".git").apply { mkdir() }
            File(gitDir, "HEAD").writeText("ref: refs/heads/main\n")
            val git = GitBaseline(context).collectWorkspaceGitInfo(access.guestCwd())
            assertEquals("main", git.branch)
            val existingAlpine = AlpineEnvironment(context, requireActiveSession = true)
            assertFalse(existingAlpine.execute(ProcessSpec(listOf("/bin/true"))).ok)
            access.writeText("from-android.txt", "android")
            vm.start(
                ProcessSpec(listOf("/bin/sh", "-c",
                    "test ! -d /sys/class/net/eth0 && test -f /etc/alpine-release && cat from-android.txt && printf alpine > from-alpine.txt"),
                    workingDir = access.guestCwd()),
                workspace,
                network = false,
            ).use { process ->
                process.outputStream.close()
                assertTrue(process.waitFor(25, TimeUnit.SECONDS))
                assertEquals(process.errorStream.bufferedReader().readText(), 0, process.exitValue())
                assertEquals("android", process.inputStream.bufferedReader().readText())
            }
            val bootTiming = com.andmx.exec.alpine.AlpineStartup.lastBoot.orEmpty()
            for (stage in listOf("prepareMs=", "spawnMs=", "readyMs=", "dispatchMs=", "commandMs=")) {
                assertTrue(bootTiming, stage in bootTiming)
            }
            assertEquals("alpine", access.readText("from-alpine.txt"))
            assertEquals("alpine", File(workspace, "from-alpine.txt").readText())
            assertTrue(access.readText("/etc/alpine-release").startsWith("3.24."))
            assertEquals("0:0 0:42", access.executeShell("stat -c '%u:%g' /bin/busybox /etc/shadow | xargs").stdout.trim())
            access.writeText("/tmp/andmx-stdin.txt", "中文\"\u0001")
            assertEquals("中文\"\u0001", access.readText("/tmp/andmx-stdin.txt"))
            assertTrue(access.deleteFile("/tmp/andmx-stdin.txt"))
            assertFalse(access.exists("/tmp/andmx-stdin.txt"))

            val result = ShellTool(context).execute(buildJsonObject { put("command", "printf 'agent'; exit 7") })
            assertTrue(result.isError)
            assertTrue(result.output, result.output.contains("agent\n[exit=7]"))
            assertTrue(com.andmx.exec.alpine.AlpineStartup.lastReuse.orEmpty().startsWith("reuse "))

            val terminal = vm.start(
                ProcessSpec(listOf("/bin/sh", "-i"), workingDir = access.guestCwd()),
                workspace,
                rows = 24,
                cols = 80,
            )
            terminal.use {
                terminal.outputStream.write("test -t 0 && printf 'tty-%s' ok; exit 0\n".toByteArray())
                terminal.outputStream.flush()
                assertTrue(terminal.waitFor(25, TimeUnit.SECONDS))
                assertEquals(0, terminal.exitValue())
                assertTrue(terminal.inputStream.bufferedReader().readText().contains("tty-ok"))
            }
            vm.start(ProcessSpec(listOf("/bin/sh", "-c", "sleep 30")), workspace).use { cancelled ->
                cancelled.destroy()
                assertTrue(cancelled.waitFor(5, TimeUnit.SECONDS))
                assertFalse(cancelled.isAlive)
                assertEquals(137, cancelled.exitValue())
            }
        } finally {
            projects.clearProject()
            check(context.getSharedPreferences("andmx_project", Context.MODE_PRIVATE).edit().commit())
            workspace.deleteRecursively()
        }
    }

    @Test
    fun runningGuestRefreshesDnsAfterWifiHandoff() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        assumeTrue(InstrumentationRegistry.getArguments().getString("alpineNetworkHandoff") == "true")
        val context = instrumentation.targetContext
        val vm = AlpineVm.get(context)
        assumeTrue(vm.isAvailable)
        val manager = context.getSystemService(android.net.ConnectivityManager::class.java)
        val original = manager.activeNetwork
        require(manager.getNetworkCapabilities(original)?.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI) == true)
        val workspace = Files.createTempDirectory(context.cacheDir.toPath(), "alpine-network-").toFile()
        fun command(script: String): String = vm.start(
            ProcessSpec(listOf("/bin/sh", "-c", script), redirectErrorStream = true), workspace, network = true,
        ).use { process ->
            process.outputStream.close()
            assertTrue(process.waitFor(30, TimeUnit.SECONDS))
            val output = process.inputStream.bufferedReader().readText().trim()
            assertEquals(output, 0, process.exitValue())
            output
        }
        fun wifi(enable: Boolean) {
            val action = if (enable) "enable" else "disable"
            android.os.ParcelFileDescriptor.AutoCloseInputStream(
                instrumentation.uiAutomation.executeShellCommand("svc wifi $action")
            ).use { it.readBytes() }
        }
        try {
            val boot = command("cat /proc/sys/kernel/random/boot_id")
            command("echo '127.0.0.1 andmx-test.local' >> /etc/hosts; echo '# before handoff' > /etc/resolv.conf")
            wifi(false)
            val deadline = android.os.SystemClock.elapsedRealtime() + 30_000
            while (true) {
                val route = com.andmx.android.DeviceNetwork.snapshots.value.route
                if (route?.network != null && route.network != original) {
                    val expected = route.servers.ifEmpty { listOf("192.168.76.3") }.first()
                    if (command("cat /etc/resolv.conf").lineSequence().any { it == "nameserver $expected" }) break
                }
                assertTrue("No default-network handoff with refreshed guest DNS", android.os.SystemClock.elapsedRealtime() < deadline)
                Thread.sleep(200)
            }
            assertEquals(boot, command("cat /proc/sys/kernel/random/boot_id"))
            assertEquals("127.0.0.1 andmx-test.local", command("grep -F andmx-test.local /etc/hosts"))
        } finally {
            wifi(true)
            try { command("sed -i '/ andmx-test.local$/d' /etc/hosts") } finally { workspace.deleteRecursively() }
        }
    }

    @Test
    fun installedPackageRemainsAvailableAfterRestartingAlpineOffline() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("alpinePackageInstall") == "true")
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val vm = AlpineVm.get(context)
        assumeTrue(vm.isAvailable)
        val workspace = Files.createTempDirectory(context.cacheDir.toPath(), "alpine-git-").toFile()
        val cwd = "/root/project"
        val proxy = InstrumentationRegistry.getArguments().getString("alpineHttpsProxy")
        val env = if (proxy == null) emptyMap() else mapOf("https_proxy" to proxy, "http_proxy" to proxy)
        try {
            vm.start(
                ProcessSpec(
                    listOf("/bin/sh", "-c", "timeout 45 apk add --no-cache git && git init -q && git status --porcelain"),
                    workingDir = cwd,
                    env = env,
                    redirectErrorStream = true,
                ),
                workspace,
                network = true,
            ).use { process ->
                process.outputStream.close()
                assertTrue("Alpine package install timed out", process.waitFor(80, TimeUnit.SECONDS))
                assertEquals(process.inputStream.bufferedReader().readText(), 0, process.exitValue())
            }
            assertTrue(File(workspace, ".git").isDirectory)
            vm.start(
                ProcessSpec(listOf("/bin/sh", "-c", "test ! -d /sys/class/net/eth0 && git rev-parse --is-inside-work-tree"),
                    workingDir = cwd, redirectErrorStream = true),
                workspace,
                network = false,
            ).use { process ->
                process.outputStream.close()
                assertTrue(process.waitFor(15, TimeUnit.SECONDS))
                assertEquals(0, process.exitValue())
                assertEquals("true", process.inputStream.bufferedReader().readText().trim())
            }
        } finally {
            workspace.deleteRecursively()
        }
    }
}
