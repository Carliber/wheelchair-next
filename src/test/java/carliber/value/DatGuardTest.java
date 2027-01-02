package carliber.value;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.zip.GZIPOutputStream;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

/**
 * Pure-IO tests for DatGuard (no World, no MC bootstrap):
 * gzip validity, decompressed-size cap, quarantine, .bak backup.
 */
public class DatGuardTest {

    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    private static File gzip(File f, byte[] raw) throws IOException {
        GZIPOutputStream out = new GZIPOutputStream(new FileOutputStream(f));
        try {
            out.write(raw);
        } finally {
            out.close();
        }
        return f;
    }

    private static void raw(File f, byte[] data) throws IOException {
        FileOutputStream out = new FileOutputStream(f);
        try {
            out.write(data);
        } finally {
            out.close();
        }
    }

    private static byte[] repeat(int n, byte v) {
        byte[] b = new byte[n];
        for (int i = 0; i < n; i++) b[i] = v;
        return b;
    }

    @Test
    public void validGzipPasses() throws Exception {
        File f = tmp.newFile("a.dat");
        gzip(f, "hello".getBytes("UTF-8"));
        assertTrue(DatGuard.isValid(f, 1024));
    }

    @Test
    public void nonGzipEmptyOrMissingRejected() throws Exception {
        File f = tmp.newFile("b.dat");
        raw(f, new byte[]{1, 2, 3, 4, 5});
        assertFalse(DatGuard.isValid(f, 1024));
        File e = tmp.newFile("empty.dat");
        assertFalse(DatGuard.isValid(e, 1024));
        assertFalse(DatGuard.isValid(new File(tmp.getRoot(), "nope.dat"), 1024));
        assertFalse(DatGuard.isValid(null, 1024));
    }

    @Test
    public void decompressedCapEnforced() throws Exception {
        File f = tmp.newFile("big.dat");
        gzip(f, repeat(64 * 1024, (byte) 'x'));
        assertFalse(DatGuard.isValid(f, 1024));
        assertTrue(DatGuard.isValid(f, 1024 * 1024));
    }

    @Test
    public void quarantineMovesAsideAndKeepsContent() throws Exception {
        File f = tmp.newFile("c.dat");
        raw(f, new byte[]{9, 8, 7});
        File q = DatGuard.quarantine(f);
        assertNotNull(q);
        assertFalse(f.exists());
        assertTrue(q.getName().startsWith("c.dat.corrupt-"));
        assertEquals(3L, q.length());
        // 同秒撞名 → 追加序号，不覆盖已有隔离文件
        File g = tmp.newFile("c.dat");
        raw(g, new byte[]{1});
        File q2 = DatGuard.quarantine(g);
        assertNotNull(q2);
        assertTrue(q2.exists());
        assertFalse(q2.getName().equals(q.getName()));
        assertEquals(3L, q.length());
    }

    @Test
    public void backupCopiesAndReplaces() throws Exception {
        File f = tmp.newFile("d.dat");
        raw(f, new byte[]{1, 2, 3});
        File bak = DatGuard.backup(f);
        assertNotNull(bak);
        assertEquals("d.dat.bak", bak.getName());
        assertEquals(3L, bak.length());
        // 写新内容后再备份 → .bak 换成新内容
        raw(f, new byte[]{4, 5, 6, 7});
        bak = DatGuard.backup(f);
        assertNotNull(bak);
        assertEquals(4L, bak.length());
        assertNull(DatGuard.backup(null));
        assertNull(DatGuard.backup(new File(tmp.getRoot(), "nope.dat")));
    }
}
