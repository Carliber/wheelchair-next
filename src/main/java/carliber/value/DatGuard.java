package carliber.value;

import java.io.BufferedInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.util.Date;
import java.util.HashSet;
import java.util.WeakHashMap;
import java.util.zip.GZIPInputStream;

/**
 * Disk-side guard for the storage WorldSavedData files ("carliber_storage" /
 * "carliber_storage_protos"). 1.7.10 MapStorage is lazy (reads a file only on
 * the first loadData) and unsafe on its own:
 * - readCompressed has NO decompressed-size cap (an oversized/gzip-bomb file
 *   can OOM the JVM);
 * - on a read failure it only printStackTrace()s and returns a freshly
 *   constructed EMPTY WorldSavedData -> the next save overwrites the corrupt
 *   file for good;
 * - saveData writes with a bare FileOutputStream (no .dat_old backup).
 * Runs before loadData() (a bad file is moved aside, never overwritten) and
 * inside writeToNBT() (MapStorage calls writeToNBT BEFORE opening/truncating
 * the FileOutputStream, so copying the old file to .bak there is safe).
 */
public final class DatGuard {
    /** hard cap on DECOMPRESSED .dat bytes (storage <=100000 keys; protos budget 1 MB compressed) */
    public static long MAX_UNCOMPRESSED_BYTES = 32L * 1024 * 1024;

    /** worlds already checked per data name (storage get() runs on every operation) */
    private static final WeakHashMap<Object, HashSet<String>> GUARDED =
            new WeakHashMap<Object, HashSet<String>>();

    private DatGuard() {
    }

    /** on-disk file of a server world's map data (the same path MapStorage writes) */
    public static File mapFile(net.minecraft.world.World world, String name) {
        if (!(world instanceof net.minecraft.world.WorldServer)) return null;
        try {
            net.minecraft.world.storage.ISaveHandler sh = world.getSaveHandler();
            return sh == null ? null : sh.getMapFileFromName(name);
        } catch (Throwable t) {
            return null;
        }
    }

    /** true = whole gzip stream readable and decompressed size <= maxBytes (non-empty) */
    public static boolean isValid(File f, long maxBytes) {
        if (f == null || !f.isFile()) return false;
        InputStream in = null;
        try {
            in = new GZIPInputStream(new BufferedInputStream(new FileInputStream(f)));
            byte[] buf = new byte[8192];
            long total = 0;
            int n;
            while ((n = in.read(buf)) > 0) {
                total += n;
                if (total > maxBytes) return false;
            }
            return total > 0;
        } catch (Throwable t) {
            return false;
        } finally {
            if (in != null) {
                try { in.close(); } catch (Throwable ignored) { }
            }
        }
    }

    /** move a bad file aside (never overwrite); returns the moved file or null */
    public static File quarantine(File f) {
        if (f == null || !f.isFile()) return null;
        String ts = new java.text.SimpleDateFormat("yyyyMMdd-HHmmss").format(new Date());
        File dst = new File(f.getParentFile(), f.getName() + ".corrupt-" + ts);
        int n = 1;
        while (dst.exists()) {
            dst = new File(f.getParentFile(), f.getName() + ".corrupt-" + ts + "-" + (n++));
        }
        return f.renameTo(dst) ? dst : null;
    }

    /** copy the current .dat to .bak (tmp + rename); returns the .bak file or null */
    public static File backup(File f) {
        if (f == null || !f.isFile()) return null;
        File bak = new File(f.getParentFile(), f.getName() + ".bak");
        File tmp = new File(f.getParentFile(), f.getName() + ".bak.tmp");
        FileInputStream in = null;
        FileOutputStream out = null;
        try {
            in = new FileInputStream(f);
            out = new FileOutputStream(tmp);
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            out.close();
            out = null;
            in.close();
            in = null;
            if (bak.exists() && !bak.delete()) return null;
            return tmp.renameTo(bak) ? bak : null;
        } catch (Throwable t) {
            return null;
        } finally {
            if (in != null) {
                try { in.close(); } catch (Throwable ignored) { }
            }
            if (out != null) {
                try { out.close(); } catch (Throwable ignored) { }
            }
            if (tmp.exists() && !bak.exists()) tmp.delete();
        }
    }

    /** once per (world, name), before MapStorage.loadData(): quarantine a bad/oversized file */
    public static void guardOnce(net.minecraft.world.World world, String name) {
        File f = mapFile(world, name);
        if (f == null) return;
        synchronized (GUARDED) {
            HashSet<String> done = GUARDED.get(world);
            if (done == null) {
                done = new HashSet<String>();
                GUARDED.put(world, done);
            }
            if (!done.add(name)) return;
        }
        if (!f.isFile()) return;
        if (isValid(f, MAX_UNCOMPRESSED_BYTES)) return;
        File q = quarantine(f);
        cpw.mods.fml.common.FMLLog.warning(
                "[carliber] %s unreadable or over %s decompressed bytes: moved to %s (a bad file is never overwritten)",
                new Object[]{f.getName(), Long.valueOf(MAX_UNCOMPRESSED_BYTES), String.valueOf(q)});
    }
}
