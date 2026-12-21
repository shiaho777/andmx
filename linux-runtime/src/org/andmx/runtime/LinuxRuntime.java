package org.andmx.runtime;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.LinkProperties;
import android.os.Build;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.nio.channels.FileLock;
import java.nio.channels.OverlappingFileLockException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Properties;
import java.util.concurrent.TimeUnit;

public final class LinuxRuntime {
    private static final String ASSETS = "linux-runtime/";
    private static final long DISK_SIZE = 512L * 1024 * 1024;
    private final Context context;
    private final File directory;
    private final File launcher;
    private final File kernel;
    private final File initramfs;
    private final File disk;

    public interface Progress {
        void update(String stage);
    }

    public LinuxRuntime(Context context) {
        this.context = context.getApplicationContext();
        directory = new File(this.context.getFilesDir(), "linux-runtime/alpine-3.24.4");
        launcher = new File(this.context.getApplicationInfo().nativeLibraryDir, "liblinux_runtime.so");
        kernel = new File(directory, "vmlinuz");
        initramfs = new File(directory, "initramfs");
        disk = new File(directory, "alpine.ext4");
    }

    public boolean isAvailable() {
        return Arrays.asList(Build.SUPPORTED_ABIS).contains("arm64-v8a") && launcher.canExecute();
    }

    public static final class Upgrade {
        public final String system;
        public final String boot;
        public final String mode;
        public final boolean createDisk;
        public final long requiredBytes;
        public final long freeBytes;

        Upgrade(String system, String boot, String mode, boolean createDisk, long freeBytes) {
            this.system = system;
            this.boot = boot;
            this.mode = mode;
            this.createDisk = createDisk;
            this.requiredBytes = (createDisk ? DISK_SIZE : 0) + ("cold".equals(mode) ? 0 : 64L * 1024 * 1024);
            this.freeBytes = freeBytes;
        }
    }

    private static String marker(File file, int max) throws IOException {
        if (!file.exists()) return "";
        if (!file.isFile() || file.length() == 0 || file.length() > max || Files.isSymbolicLink(file.toPath()))
            throw new IOException("Invalid Alpine " + file.getName().replace('.', ' '));
        return new String(Files.readAllBytes(file.toPath()), StandardCharsets.US_ASCII);
    }

    static void verifyDisk(File file) throws IOException {
        if (!file.isFile() || Files.isSymbolicLink(file.toPath()) || file.length() != DISK_SIZE)
            throw new IOException("Unexpected Alpine disk size. The existing disk was kept.");
        try (RandomAccessFile image = new RandomAccessFile(file, "r")) {
            image.seek(1024 + 56);
            if (image.readUnsignedByte() != 0x53 || image.readUnsignedByte() != 0xef)
                throw new IOException("Unsupported disk format. Expected ext4.");
        }
    }

    static Upgrade inspect(File directory, Properties manifest, String bundled) throws IOException {
        String system = manifest.getProperty("system", "");
        if (!system.matches("3\\.24\\.[0-9]+") || !"1".equals(manifest.getProperty("bootProtocol")) ||
                bundled == null || !bundled.matches("[a-f0-9]{64}") || !bundled.equals(manifest.getProperty("boot")))
            throw new IOException("Invalid Alpine boot version");
        if (!"1".equals(manifest.getProperty("diskFormat")) ||
                !Long.toString(DISK_SIZE).equals(manifest.getProperty("diskBytes")))
            throw new IOException("Unsupported disk format");
        String diskVersion = marker(new File(directory, "disk.version"), 1);
        String installed = marker(new File(directory, "system.version"), 32);
        if ((!diskVersion.isEmpty() && !"1".equals(diskVersion)) ||
                (!installed.isEmpty() && !installed.matches("3\\.24\\.[0-9]+")))
            throw new IOException("Unsupported disk format");
        File disk = new File(directory, "alpine.ext4");
        boolean create = Files.notExists(disk.toPath(), java.nio.file.LinkOption.NOFOLLOW_LINKS);
        File version = new File(directory, "boot.version");
        if (create && (!diskVersion.isEmpty() || !installed.isEmpty() || version.exists()))
            throw new IOException("Alpine disk missing");
        if (!create) verifyDisk(disk);
        boolean pending = new File(directory, "upgrade.pending").exists();
        boolean current = !create && version.isFile() && version.length() == 64 &&
            bundled.equals(marker(version, 64)) && validBoot(new File(directory, "vmlinuz"), new File(directory, "initramfs"), bundled);
        String mode = pending ? "recovery" : create ? "first-install" : current ? "cold" : "boot-update";
        return new Upgrade(system, bundled, mode, create, directory.getUsableSpace());
    }

    private Upgrade plan() throws IOException {
        Properties manifest = new Properties();
        try (InputStream input = context.getAssets().open(ASSETS + "runtime.properties")) {
            manifest.load(input);
        }
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(
                context.getAssets().open(ASSETS + "boot.version"), StandardCharsets.US_ASCII))) {
            return inspect(directory, manifest, reader.readLine());
        }
    }

    public Upgrade preflight() throws IOException {
        if (!isAvailable()) throw new IOException("The ARM64 Linux engine is unavailable");
        try (DiskGuard guard = lockDisk()) {
            return plan();
        }
    }

    public String prepare(Progress progress) throws IOException {
        if (!isAvailable()) throw new IOException("The ARM64 Linux engine is unavailable");
        try (DiskGuard guard = lockDisk()) {
            Upgrade upgrade = plan();
            if (upgrade.freeBytes < upgrade.requiredBytes) throw new IOException("No space for Alpine upgrade");
            File version = new File(directory, "boot.version");
            File diskVersion = new File(directory, "disk.version");
            File systemVersion = new File(directory, "system.version");
            File journal = new File(directory, "upgrade.pending");
            String bundled = upgrade.boot;
            prepareKeymap();
            if ("cold".equals(upgrade.mode)) {
                if (!diskVersion.exists()) writeMarker(diskVersion, "1");
                if (!systemVersion.exists()) writeMarker(systemVersion, upgrade.system);
                return upgrade.mode;
            }
            writeMarker(journal, bundled);
            progress.update("Preparing Alpine from the app");
            File nextKernel = stageBootAsset("vmlinuz", kernel);
            File nextInit = stageBootAsset("initramfs", initramfs);
            if (!validBoot(nextKernel, nextInit, bundled)) throw new IOException("Invalid boot checksum");
            Files.deleteIfExists(version.toPath());
            replace(nextKernel, kernel);
            replace(nextInit, initramfs);
            if (upgrade.createDisk) createDisk();
            if (!systemVersion.exists()) writeMarker(systemVersion, upgrade.system);
            writeMarker(diskVersion, "1");
            writeMarker(version, bundled);
            Files.delete(journal.toPath());
            progress.update("Alpine is ready to boot");
            return upgrade.mode;
        }
    }

    public Console openConsole(boolean allowNetwork, File control, File home, File workspace) throws IOException {
        DiskGuard guard = lockDisk();
        try {
            if (new File(directory, "upgrade.pending").exists() || !new File(directory, "boot.version").isFile() || !kernel.isFile() || !initramfs.isFile() || disk.length() != DISK_SIZE) {
                throw new IOException("Prepare Alpine before opening a console");
            }
            List<String> args = new ArrayList<>();
            String boot = "console=ttyAMA0 quiet loglevel=3 panic=5";
            if (workspace != null) boot += " runtime.workspace=1";
            if (allowNetwork) {
                boot += " runtime.dns=" + dnsServer();
            }
            Collections.addAll(args, launcher.getAbsolutePath(), "-M", "virt", "-accel", "tcg",
                "-cpu", "cortex-a57", "-smp", "2", "-m", "384", "-display", "none",
                "-L", directory.getAbsolutePath(), "-nodefaults", "-monitor", "none", "-serial", "stdio", "-no-reboot",
                "-kernel", kernel.getAbsolutePath(), "-initrd", initramfs.getAbsolutePath(),
                "-append", boot,
                "-drive", "file=" + disk.getAbsolutePath() + ",if=none,id=alpine,format=raw,cache=writethrough",
                "-device", "virtio-blk-device,drive=alpine");
            if (allowNetwork) {
                Collections.addAll(args, "-netdev", "user,id=alpine-net,net=192.168.76.0/24",
                    "-device", "virtio-net-device,netdev=alpine-net");
            } else {
                Collections.addAll(args, "-nic", "none");
            }
            share(args, "control", control);
            share(args, "home", home);
            if (workspace != null) share(args, "workspace", workspace);
            ProcessBuilder builder = new ProcessBuilder(args).directory(directory).redirectErrorStream(true);
            builder.environment().clear();
            builder.environment().put("LD_LIBRARY_PATH", launcher.getParent());
            return new Console(builder.start(), guard);
        } catch (IOException | RuntimeException failure) {
            guard.close();
            throw failure;
        }
    }

    private String dnsServer() {
        ConnectivityManager network = context.getSystemService(ConnectivityManager.class);
        LinkProperties link = network == null ? null : network.getLinkProperties(network.getActiveNetwork());
        if (link != null) {
            for (InetAddress address : link.getDnsServers()) {
                if (address instanceof Inet4Address) return address.getHostAddress();
            }
        }
        return "192.168.76.3";
    }

    private DiskGuard lockDisk() throws IOException {
        if (!directory.mkdirs() && !directory.isDirectory()) {
            throw new IOException("Cannot create the Linux environment directory");
        }
        RandomAccessFile file = new RandomAccessFile(new File(directory, "console.lock"), "rw");
        try {
            FileLock lock = file.getChannel().tryLock();
            if (lock != null) return new DiskGuard(file, lock);
        } catch (OverlappingFileLockException ignored) {
        } catch (IOException | RuntimeException failure) {
            file.close();
            throw failure;
        }
        file.close();
        throw new IOException("Close the active Alpine session before starting another one");
    }

    private static void share(List<String> args, String name, File directory) throws IOException {
        if (!directory.isDirectory()) throw new IOException("Unavailable Alpine share: " + directory);
        String path = directory.getCanonicalPath().replace(",", ",,");
        Collections.addAll(args, "-fsdev", "local,id=" + name + ",path=" + path + ",security_model=none",
            "-device", "virtio-9p-device,fsdev=" + name + ",mount_tag=andmx_" + name);
    }

    private void prepareKeymap() throws IOException {
        File keymaps = new File(directory, "keymaps");
        Files.createDirectories(keymaps.toPath());
        File keymap = new File(keymaps, "en-us");
        if (keymap.isFile()) return;
        File partial = new File(keymaps, "en-us.partial");
        try (InputStream input = context.getAssets().open(ASSETS + "keymaps/en-us");
             OutputStream output = new FileOutputStream(partial)) {
            copy(input, output, 128 * 1024);
        }
        replace(partial, keymap);
    }

    private static void writeMarker(File target, String value) throws IOException {
        File partial = new File(target.getParentFile(), target.getName() + ".partial");
        Files.write(partial.toPath(), value.getBytes(StandardCharsets.US_ASCII));
        replace(partial, target);
    }

    static boolean validBoot(File kernel, File init, String expected) throws IOException {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] buffer = new byte[65536];
            for (File file : new File[]{kernel, init}) {
                if (!file.isFile() || Files.isSymbolicLink(file.toPath()) || file.length() <= 0 || file.length() > 32L * 1024 * 1024) return false;
                try (InputStream stream = Files.newInputStream(file.toPath())) {
                    int n;
                    while ((n = stream.read(buffer)) != -1) digest.update(buffer, 0, n);
                }
            }
            StringBuilder value = new StringBuilder();
            for (byte b : digest.digest()) value.append(String.format(java.util.Locale.US, "%02x", b & 255));
            return expected.contentEquals(value);
        } catch (NoSuchAlgorithmException error) {
            throw new IOException(error);
        }
    }

    private File stageBootAsset(String name, File target) throws IOException {
        File partial = new File(directory, name + ".partial");
        try (InputStream input = context.getAssets().open(ASSETS + name);
             OutputStream output = new FileOutputStream(partial)) {
            copy(input, output, 32L * 1024 * 1024);
        }
        return partial;
    }

    private void createDisk() throws IOException {
        File partial = new File(directory, "alpine.ext4.partial");
        try {
            try (InputStream input = context.getAssets().open(ASSETS + "disk.template");
                 RandomAccessFile output = new RandomAccessFile(partial, "rw")) {
                AlpineDiskImage.expand(input, output, DISK_SIZE);
                output.getFD().sync();
            }
            verifyDisk(partial);
            Files.move(partial.toPath(), disk.toPath());
        } finally {
            Files.deleteIfExists(partial.toPath());
        }
    }

    private static long copy(InputStream input, OutputStream output, long limit) throws IOException {
        byte[] bytes = new byte[64 * 1024];
        long total = 0;
        int count;
        while ((count = input.read(bytes)) != -1) {
            total += count;
            if (total > limit) throw new IOException("Alpine artifact exceeds its size limit");
            output.write(bytes, 0, count);
        }
        return total;
    }

    private static void replace(File from, File to) throws IOException {
        Files.move(from.toPath(), to.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
    }

    public static final class Console implements AutoCloseable {
        private final Process process;
        private final DiskGuard guard;

        private Console(Process process, DiskGuard guard) {
            this.process = process;
            this.guard = guard;
        }

        public InputStream input() { return process.getInputStream(); }

        public boolean isAlive() { return process.isAlive(); }

        public void stop() { process.destroy(); }

        public int waitFor() throws InterruptedException { return process.waitFor(); }

        @Override
        public synchronized void close() throws IOException {
            boolean interrupted = false;
            try {
                if (process.isAlive()) {
                    stop();
                    try {
                        if (!process.waitFor(2, TimeUnit.SECONDS)) process.destroyForcibly();
                    } catch (InterruptedException failure) {
                        interrupted = true;
                        process.destroyForcibly();
                    }
                }
                while (process.isAlive()) {
                    try {
                        process.waitFor();
                    } catch (InterruptedException failure) {
                        interrupted = true;
                    }
                }
            } finally {
                try {
                    guard.close();
                } finally {
                    if (interrupted) Thread.currentThread().interrupt();
                }
            }
        }
    }

    private static final class DiskGuard implements AutoCloseable {
        private final RandomAccessFile file;
        private final FileLock lock;

        private DiskGuard(RandomAccessFile file, FileLock lock) {
            this.file = file;
            this.lock = lock;
        }

        @Override
        public void close() throws IOException {
            try {
                if (lock.isValid()) lock.release();
            } finally {
                file.close();
            }
        }
    }
}
