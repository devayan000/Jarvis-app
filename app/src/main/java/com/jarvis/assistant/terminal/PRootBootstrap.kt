package com.jarvis.assistant.terminal

import android.content.Context
import com.jarvis.assistant.JarvisApp
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.nio.file.FileSystems
import java.nio.file.Files
import java.util.zip.GZIPInputStream

/**
 * Termux-style runtime bootstrap for the terminal.
 * Downloads a static proot binary (~1.5 MB) and an Alpine Linux rootfs (~30 MB)
 * on first use, so package commands (pkg/apt/apk) and python/node run inside a
 * real Linux filesystem without growing the APK size.
 */
object PRootBootstrap {

    private const val PROOT_URL = "https://github.com/ysdragon/proot-static/releases/download/v5.4.0/proot-aarch64-static"
    private const val ROOTFS_URL = "https://dl-cdn.alpinelinux.org/alpine/v3.19/releases/aarch64/alpine-minirootfs-3.19.1-aarch64.tar.gz"

    @Volatile
    private var cachedBase: File? = null

    fun baseDir(): File {
        cachedBase?.let { return it }
        val ctx: Context = JarvisApp.instance.applicationContext
        val dir = File(ctx.filesDir, "proot_env")
        if (!dir.exists()) dir.mkdirs()
        cachedBase = dir
        return dir
    }

    private fun prootBin(): File = File(baseDir(), "proot")

    /** True when a tool is already installed inside the Linux rootfs. */
    fun hasTool(tool: String): Boolean {
        val names = listOf(
            "bin/" + tool, "usr/bin/" + tool, "sbin/" + tool, "usr/sbin/" + tool,
            "bin/" + tool + "3", "usr/bin/" + tool + "3"
        )
        return names.any { val file = File(rootfsDir(), it); file.exists() || Files.isSymbolicLink(file.toPath()) }
    }

    /** Runs one command inside the Linux rootfs and returns (ok, output). */
    fun runRaw(inner: String): Pair<Boolean, String> = runCatching {
        val process = processBuilder(inner).start()
        val tracked = TerminalManager.track(process)
        val output = StringBuilder()
        val reader = Thread { process.inputStream.bufferedReader().forEachLine { output.appendLine(it) } }
        reader.start()
        val exited = process.waitFor(20, java.util.concurrent.TimeUnit.MINUTES)
        if (!exited) process.destroyForcibly()
        reader.join(3000)
        TerminalManager.untrack(tracked)
        (exited && process.exitValue() == 0) to output.toString().trim()
    }.getOrElse { false to (it.message ?: "unknown error") }

    private fun rootfsDir(): File = File(baseDir(), "rootfs")

    fun isReady(): Boolean {
        val proot = prootBin()
        val sh = File(rootfsDir(), "bin/sh")
        return proot.exists() && proot.canExecute() && (sh.exists() || Files.isSymbolicLink(sh.toPath())) && File(rootfsDir(), "bin/busybox").canExecute()
    }

    /** Downloads and extracts everything needed. Safe to call more than once. */
    @Synchronized
    fun setup(onProgress: (String) -> Unit = {}): Boolean {
        val ctx: Context = JarvisApp.instance.applicationContext
        check(android.os.Build.SUPPORTED_ABIS.contains("arm64-v8a")) { "The built-in Linux runtime needs a 64-bit ARM Android device." }
        // 1. Static proot binary
        val proot = prootBin()
        if (!proot.exists() || proot.length() < 100_000L) {
            onProgress("Downloading proot (~1.5 MB)...")
            download(PROOT_URL, proot)
        }
        proot.setExecutable(true, false)
        // 2. Alpine Linux rootfs
        val rootfs = rootfsDir()
        if (!File(rootfs, "bin/sh").exists() && !Files.isSymbolicLink(File(rootfs, "bin/sh").toPath())) {
            onProgress("Downloading Alpine Linux rootfs (~30 MB)...")
            val archive = File(ctx.cacheDir, "alpine-minirootfs.tar.gz")
            download(ROOTFS_URL, archive)
            onProgress("Extracting rootfs...")
            extractTarGz(archive, rootfs)
            archive.delete()
        }
        // 3. DNS for package downloads inside the rootfs
        val resolv = File(rootfs, "etc/resolv.conf")
        if (!resolv.exists() || !resolv.readText().contains("nameserver")) {
            resolv.parentFile?.mkdirs()
            resolv.writeText("nameserver 8.8.8.8\nnameserver 1.1.1.1\n")
        }
        return isReady()
    }

    fun processBuilder(inner: String): ProcessBuilder {
        val temp = File(baseDir(), "tmp").apply { mkdirs() }
        return ProcessBuilder(launchCommand(inner)).redirectErrorStream(true).apply {
            environment()["PROOT_TMP_DIR"] = temp.absolutePath
            environment()["TMPDIR"] = temp.absolutePath
            environment()["PROOT_NO_SECCOMP"] = "1"
        }
    }

    /** Full proot launcher: runs [inner] inside the Linux rootfs. */
    fun launchCommand(inner: String): List<String> {
        val rootfs = rootfsDir().absolutePath
        File(rootfs, "workspace").mkdirs()
        val cwd = TerminalManager.currentDir()
        val workDir = if (cwd.startsWith("/sdcard") || cwd.startsWith("/storage")) cwd else "/root"
        val appFiles = baseDir().parentFile?.absolutePath ?: ""
        val args = mutableListOf(
            prootBin().absolutePath,
            "--kill-on-exit",
            "-r", rootfs,
            "-0",
            "-w", "/workspace",
            "-b", cwd + ":/workspace",
            "-b", "/dev",
            "-b", "/proc",
            "-b", "/sys",
            "-b", "/sdcard:/sdcard"
        )
        if (appFiles.isNotBlank()) {
            File(rootfs, appFiles.removePrefix("/")).mkdirs()
            args += listOf("-b", appFiles + ":/jarvis-files", "-b", appFiles + ":" + appFiles)
        }
        args += listOf("/bin/sh", "-c", "export HOME=/root; export PATH=/root/.jarvis-venv/bin:/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin; " + inner)
        return args
    }

    private fun download(url: String, dest: File) {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.connectTimeout = 15000
        conn.readTimeout = 120000
        conn.instanceFollowRedirects = true
        try {
            conn.connect()
            check(conn.responseCode in 200..299) { "Runtime download failed: HTTP " + conn.responseCode }
            dest.parentFile?.mkdirs()
            val tmp = File(dest.absolutePath + ".part")
            val total = conn.contentLengthLong
            var done = 0L
            conn.inputStream.use { input ->
                FileOutputStream(tmp).use { out ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val n = input.read(buf)
                        if (n == -1) break
                        out.write(buf, 0, n)
                        done += n
                    }
                }
            }
            if (total > 0 && done < total) {
                tmp.delete()
                throw IllegalStateException("Download incomplete ($done/$total bytes)")
            }
            val expected = when (url) {
                PROOT_URL -> "45e81182f839a1752d8c8408e7d4569a58ae51d4331326d7f662a105f859ce79"
                ROOTFS_URL -> "7ef5eef3a5b1d198dfb1610cde1ef5b0755ff5d838fb1e5e1b9f42b59214820f"
                else -> throw IllegalStateException("Unknown Linux runtime download.")
            }
            val digest = java.security.MessageDigest.getInstance("SHA-256")
            tmp.inputStream().use { stream ->
                val buffer = ByteArray(65536)
                var n = stream.read(buffer)
                while (n != -1) { digest.update(buffer, 0, n); n = stream.read(buffer) }
            }
            val actual = digest.digest().joinToString("") { "%02x".format(it.toInt() and 255) }
            if (actual != expected) { tmp.delete(); throw IllegalStateException("Linux runtime verification failed. Download it again.") }
            if (!tmp.renameTo(dest)) {
                dest.delete()
                if (!tmp.renameTo(dest)) throw IllegalStateException("Could not save download")
            }
        } finally {
            conn.disconnect()
        }
    }

    /** Minimal tar.gz extractor that keeps symlinks and exec permissions. */
    private fun extractTarGz(archive: File, dest: File) {
        dest.mkdirs()
        GZIPInputStream(FileInputStream(archive), 64 * 1024).use { input ->
            val header = ByteArray(512)
            var pendingLongName: String? = null
            while (readFully(input, header)) {
                if (isAllZero(header)) break
                var name = readString(header, 0, 100)
                val size = readOctal(header, 124, 12) ?: 0L
                val type = header[156].toInt().toChar()
                val linkName = readString(header, 157, 100)
                val mode = readOctal(header, 100, 8) ?: 0
                if (name.startsWith("./")) name = name.substring(2)
                if (type == 'L') {
                    val body = ByteArray(size.toInt())
                    readFully(input, body)
                    pendingLongName = String(body, Charsets.UTF_8).trimEnd('\u0000')
                    skipFully(input, (512L - size % 512L) % 512L)
                    continue
                }
                if (pendingLongName != null) {
                    name = pendingLongName
                    pendingLongName = null
                }
                val target = File(dest, name)
                when (type) {
                    '5' -> target.mkdirs()
                    '2' -> {
                        target.parentFile?.mkdirs()
                        target.delete()
                        runCatching {
                            Files.createSymbolicLink(target.toPath(), FileSystems.getDefault().getPath(linkName))
                        }
                    }
                    '1' -> {
                        target.parentFile?.mkdirs()
                        runCatching { Files.createLink(target.toPath(), File(dest, linkName).toPath()) }
                    }
                    '0', '\u0000' -> {
                        target.parentFile?.mkdirs()
                        FileOutputStream(target).use { out -> copyExactly(input, out, size) }
                        applyMode(target, mode)
                    }
                    else -> skipFully(input, size)
                }
                val consumed = if (size % 512L == 0L) size else size + (512L - size % 512L)
                if (type == '0' || type == '\u0000') skipFully(input, consumed - size)
                else if (type != '5') skipFully(input, if (type == '1' || type == '2') consumed else consumed - size)
            }
        }
    }

    private fun applyMode(file: File, mode: Long) {
        android.system.Os.chmod(file.absolutePath, mode.toInt() and 0x1ff)
    }

    private fun readFully(input: java.io.InputStream, buf: ByteArray): Boolean {
        var off = 0
        while (off < buf.size) {
            val n = input.read(buf, off, buf.size - off)
            if (n == -1) return off == buf.size // EOF mid-block means truncated archive
            off += n
        }
        return true
    }

    private fun skipFully(input: java.io.InputStream, count: Long) {
        var remaining = count
        while (remaining > 0) {
            val n = input.skip(remaining)
            if (n <= 0) {
                if (input.read() == -1) break
                remaining -= 1
            } else remaining -= n
        }
    }

    private fun copyExactly(input: java.io.InputStream, out: FileOutputStream, count: Long) {
        var remaining = count
        val buf = ByteArray(64 * 1024)
        while (remaining > 0) {
            val n = input.read(buf, 0, if (remaining < buf.size) remaining.toInt() else buf.size)
            if (n == -1) throw IllegalStateException("Truncated tar entry")
            out.write(buf, 0, n)
            remaining -= n
        }
    }

    private fun isAllZero(buf: ByteArray): Boolean {
        for (b in buf) if (b.toInt() != 0) return false
        return true
    }

    private fun readString(buf: ByteArray, off: Int, len: Int): String {
        var end = off
        while (end < off + len && buf[end].toInt() != 0) end++
        return String(buf, off, end - off, Charsets.UTF_8)
    }

    private fun readOctal(buf: ByteArray, off: Int, len: Int): Long? {
        val s = readString(buf, off, len).trim(' ', '\u0000')
        if (s.isEmpty()) return null
        return runCatching { java.lang.Long.parseLong(s, 8) }.getOrNull()
    }
}
