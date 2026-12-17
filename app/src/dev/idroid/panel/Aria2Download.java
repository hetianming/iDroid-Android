// SPDX-License-Identifier: GPL-3.0-or-later

package dev.idroid.panel;

import android.content.Context;
import android.system.Os;
import android.util.Log;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;

/**
 * [custom] Optional fast firmware download through the bundled aria2 binary, which the
 * firmware guide's "aria2 download" switch turns on. aria2 downloads the WHOLE IPSW with many
 * parallel connections (Apple's CDN throttles a single connection, so many ranges go faster),
 * then DownloadService hands the completed local IPSW to FirmwareInstall (-local-ipsw), which
 * reuses the very same official extraction the "select a local IPSW" guide step uses.
 *
 * This is OFF by default: the untouched official on-demand range downloader (FirmwareDownload)
 * stays the default, so official behaviour is 100% unchanged unless the user opts in. The
 * binary is the stock aria2 1.37 aarch64 static build from the official release; it lives in
 * lib/arm64-v8a/libaria2c.so and is executed from nativeLibraryDir, exactly like libikernel.so.
 */
final class Aria2Download {
    private static final String TAG = "iDroid";

    /** Preference key in "panel"; false by default. */
    static final String KEY = "firmware-aria2";
    static final boolean DEFAULT = false;

    static boolean enabled(Context c) {
        return c.getSharedPreferences("panel", Context.MODE_PRIVATE).getBoolean(KEY, DEFAULT);
    }

    static void setEnabled(Context c, boolean on) {
        c.getSharedPreferences("panel", Context.MODE_PRIVATE).edit().putBoolean(KEY, on).apply();
    }

    /** The aria2 executable as Android unpacked it into the native library dir. */
    static File binary(Context c) {
        return new File(c.getApplicationInfo().nativeLibraryDir, "libaria2c.so");
    }

    static boolean available(Context c) {
        File b = binary(c);
        return b.exists() && b.length() > 0;
    }

    static File dir(Context c) {
        return FirmwareDownload.dir(c);
    }

    /** The complete IPSW aria2 writes; its name is fixed so a stopped download resumes. */
    static File ipsw(Context c) {
        Device d = Device.current(c);
        return new File(dir(c), d.model + "_" + d.build + "_Restore.ipsw");
    }

    private static File control(Context c) {
        return new File(ipsw(c).getPath() + ".aria2");
    }

    /** Space the full-ISPW download needs on top of what unpacking a local IPSW needs. */
    static long spaceNeeded(Context c) {
        Device d = Device.current(c);
        long unpack = Math.max(0, d.storageNeeded - d.downloadTotal());
        return Math.max(0, d.ipswSize - have(c)) + unpack;
    }

    static boolean spaceOk(Context c) {
        return new File(Kernel.home(c), "setup-ignore-space").exists()
                || Setup.freeStorage(c) >= spaceNeeded(c);
    }

    /** Bytes of a previous aria2 download that can be resumed (0 if it cannot). */
    static long have(Context c) {
        File f = ipsw(c);
        if (!f.exists()) return 0;
        long n = f.length();
        return n > 0 && n <= Device.current(c).ipswSize && control(c).exists() ? n : 0;
    }

    private final Context context;
    private final Device device;
    private volatile Process process;
    private volatile boolean stopped;

    Aria2Download(Context c) {
        context = c.getApplicationContext();
        device = Device.current(context);
    }

    /** Ends the download where it is; run() then returns false with the PAUSED phase. */
    void stop() {
        stopped = true;
        Process p = process;
        if (p != null) p.destroyForcibly();
    }

    boolean wasStopped() {
        return stopped;
    }

    /** Removes what aria2 had written (used on cancel and before a fresh download). */
    static void delete(Context c) {
        File f = ipsw(c), ctl = control(c);
        if (f.exists() && !f.delete()) Log.w(TAG, "cannot delete " + f);
        if (ctl.exists() && !ctl.delete()) Log.w(TAG, "cannot delete " + ctl);
    }

    /**
     * Downloads the whole IPSW with aria2, feeding FirmwareDownload.status so the guide and the
     * notification show the real progress. Returns true only when the file is complete and of
     * the expected size. On any failure it leaves a resumable partial download in place.
     */
    boolean run() {
        FirmwareDownload.Status s = FirmwareDownload.status;
        s.error = null;
        s.noSpace = false;
        s.speed = 0;
        s.totalBytes = device.ipswSize;  // progress denominator is now the whole IPSW
        File out = ipsw(context);
        long have = have(context);

        // A leftover that cannot be resumed (different firmware, no control file) starts over.
        if (out.exists() && have == 0) {
            if (!out.delete()) {
                fail(s, "cannot replace the old IPSW", false);
                return false;
            }
        }
        have = have(context);
        s.done = have;

        // Space: the remaining download plus what unpacking a local IPSW needs.
        long unpack = Math.max(0, device.storageNeeded - device.downloadTotal());
        long need = device.ipswSize - have + unpack;
        if (!new File(Kernel.home(context), "setup-ignore-space").exists()
                && Setup.freeStorage(context) < need) {
            fail(s, "not enough free storage for the full firmware", true);
            return false;
        }

        File ca = caBundle(context);
        File bin = binary(context);
        if (!bin.exists()) {
            fail(s, "aria2 binary not available", false);
            return false;
        }
        try {
            Os.chmod(bin.getPath(), 0755);
        } catch (Exception e) {
            Log.w(TAG, "cannot chmod aria2 binary", e);
        }

        ProcessBuilder b = new ProcessBuilder();
        b.command().add(bin.getPath());
        // Many connections: Apple's CDN gives each connection only so much speed.
        b.command().add("--max-connection-per-server=16");
        b.command().add("--split=16");
        b.command().add("--min-split-size=1M");
        b.command().add("--file-allocation=none");
        b.command().add("--continue=true");
        b.command().add("--auto-file-renaming=false");
        b.command().add("--allow-overwrite=false");
        b.command().add("--summary-interval=0");
        b.command().add("--console-log-level=warn");
        b.command().add("--retry-wait=2");
        b.command().add("--max-tries=10");
        b.command().add("--timeout=60");
        // The static binary has no bionic DNS; resolve through the async resolver.
        b.command().add("--async-dns=true");
        b.command().add("--async-dns-server=8.8.8.8,1.1.1.1,223.5.5.5,114.114.114.114");
        if (ca != null) {
            b.command().add("--ca-certificate=" + ca.getPath());
            b.command().add("--check-certificate=true");
        } else {
            // Without a trust bundle the download would fail outright; the firmware's own
            // HMAC check in fwprep still rejects any tampered bytes at install time.
            b.command().add("--check-certificate=false");
        }
        b.command().add("--dir=" + out.getParent());
        b.command().add("--out=" + out.getName());
        b.command().add(device.ipswUrl);
        b.directory(dir(context));
        b.redirectErrorStream(true);

        try {
            process = b.start();
        } catch (IOException e) {
            fail(s, "cannot start aria2: " + e.getMessage(), false);
            return false;
        }
        // Drain aria2's output so its pipe never fills and blocks the download.
        Thread drainer = new Thread(() -> {
            try (BufferedReader r = new BufferedReader(new InputStreamReader(process.getInputStream()))) {
                for (String line; (line = r.readLine()) != null; ) {
                    if (line.contains("error") || line.contains("ERROR"))
                        Log.w(TAG, "aria2: " + line);
                }
            } catch (IOException ignored) {
            }
        }, "iDroid-aria2-out");
        drainer.setDaemon(true);
        drainer.start();

        s.phase = FirmwareDownload.Phase.DOWNLOADING;
        long sampleAt = System.nanoTime(), sampleDone = have;
        boolean finished = false;
        while (!stopped && process.isAlive()) {
            long now = System.nanoTime();
            long bytes = out.exists() ? out.length() : 0;
            if (bytes > device.ipswSize) bytes = device.ipswSize;
            s.done = bytes;
            if (now - sampleAt >= 1_000_000_000L) {
                double rate = (s.done - sampleDone) * 1e9 / (now - sampleAt);
                s.speed = s.speed == 0 ? rate : 0.7 * s.speed + 0.3 * rate;
                sampleAt = now;
                sampleDone = s.done;
            }
            if (s.done >= device.ipswSize) {
                finished = true;
                break;
            }
            try {
                Thread.sleep(500);
            } catch (InterruptedException e) {
                stopped = true;
                Thread.currentThread().interrupt();
            }
        }
        Process p = process;
        if (p != null && p.isAlive()) p.destroyForcibly();
        try {
            p.waitFor();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        process = null;

        if (stopped) {
            s.phase = FirmwareDownload.Phase.PAUSED;
            return false;
        }
        long finalSize = out.exists() ? out.length() : 0;
        if (finished && finalSize == device.ipswSize) {
            s.done = finalSize;
            s.speed = 0;
            s.phase = FirmwareDownload.Phase.DONE;
            Log.i(TAG, "aria2: full IPSW downloaded (" + finalSize + " bytes)");
            return true;
        }
        // Incomplete: keep the .aria2 control file so the next run resumes.
        s.done = finalSize;
        fail(s, "aria2 download stopped at " + Setup.bytes(finalSize), false);
        return false;
    }

    private static void fail(FirmwareDownload.Status s, String message, boolean noSpace) {
        s.error = message;
        s.noSpace = noSpace;
        s.speed = 0;
        s.phase = FirmwareDownload.Phase.FAILED;
        Log.w(TAG, "aria2: " + message);
    }

    /**
     * Concatenates the system's CA certificates into one PEM bundle aria2 can read. Android
     * keeps them as individual hash-named files, while aria2 wants a single file. Falls back to
     * null when the store is unreadable (run() then disables certificate checking).
     */
    private static File caBundle(Context c) {
        File store = new File("/system/etc/security/cacerts");
        File[] certs = store.listFiles((d, n) -> n.endsWith(".0"));
        if (certs == null || certs.length == 0) return null;
        File out = new File(c.getFilesDir(), "aria2-ca-bundle.pem");
        try (FileOutputStream o = new FileOutputStream(out)) {
            byte[] buf = new byte[8192];
            for (File cert : certs) {
                try (InputStream in = new java.io.FileInputStream(cert)) {
                    for (int n; (n = in.read(buf)) > 0; ) o.write(buf, 0, n);
                } catch (IOException e) {
                    Log.w(TAG, "cannot read CA " + cert);
                }
            }
            o.flush();
            return out.length() > 0 ? out : null;
        } catch (IOException e) {
            Log.w(TAG, "cannot write CA bundle", e);
            return null;
        }
    }
}
