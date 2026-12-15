package wheelchair.network;

import wheelchair.WheelchairMod;
import wheelchair.value.StorageData;
import net.minecraft.entity.player.EntityPlayerMP;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** push storage snapshots to the players (delta on action, full on open/deposit-all) */
public class StorageNet {
    /** per-chunk payload budget: entries count and compressed-NBT bytes */
    private static final int CHUNK_ENTRIES = 200;
    private static final int CHUNK_NBT_BYTES = 256 * 1024;
    private static final int CHUNK_RES = 2000;

    /** single-uid delta: only players that have a storage-backed page open */
    public static void broadcast(EntityPlayerMP self, StorageData st, String uid) {
        long count = st.count(uid);
        PacketStorageSync pkt = new PacketStorageSync(uid, count);
        for (Object o : net.minecraft.server.MinecraftServer.getServer().getConfigurationManager().playerEntityList) {
            if (o instanceof EntityPlayerMP && hasStorageOpen((EntityPlayerMP) o)) {
                WheelchairMod.network.sendTo(pkt, (EntityPlayerMP) o);
            }
        }
    }

    /** full snapshot: the actor only (chunked, so huge maps never exceed the packet limit) */
    public static void broadcastFull(EntityPlayerMP self, StorageData st) {
        if (self == null) return;
        sendFull(self, st);
    }

    public static void sendFull(EntityPlayerMP p, StorageData st) {
        PacketStorageSync snap = new PacketStorageSync(true, st);
        List<Map.Entry<String, long[]>> es =
                new ArrayList<Map.Entry<String, long[]>>(snap.entries.entrySet());
        List<Map.Entry<String, Long>> rs =
                new ArrayList<Map.Entry<String, Long>>(snap.resEntries.entrySet());
        List<PacketStorageSync> out = new ArrayList<PacketStorageSync>();
        int i = 0, r = 0;
        while (i < es.size() || r < rs.size()) {
            LinkedHashMap<String, long[]> ce = new LinkedHashMap<String, long[]>();
            LinkedHashMap<String, byte[]> cn = new LinkedHashMap<String, byte[]>();
            LinkedHashMap<String, Long> cr = new LinkedHashMap<String, Long>();
            int bytes = 0;
            while (i < es.size() && ce.size() < CHUNK_ENTRIES) {
                Map.Entry<String, long[]> e = es.get(i);
                byte[] nb = snap.nbt.get(e.getKey());
                int sz = nb == null ? 0 : nb.length;
                if (bytes + sz > CHUNK_NBT_BYTES && !ce.isEmpty()) break;
                ce.put(e.getKey(), e.getValue());
                if (nb != null) cn.put(e.getKey(), nb);
                bytes += sz;
                i++;
            }
            while (r < rs.size() && cr.size() < CHUNK_RES) {
                Map.Entry<String, Long> e = rs.get(r++);
                cr.put(e.getKey(), e.getValue());
            }
            out.add(new PacketStorageSync(true, ce, cn, cr, out.size(), 0));
        }
        if (out.isEmpty()) {
            out.add(new PacketStorageSync(true, new LinkedHashMap<String, long[]>(),
                    new LinkedHashMap<String, byte[]>(), new LinkedHashMap<String, Long>(), 0, 1));
        }
        int parts = out.size();
        for (int k = 0; k < parts; k++) {
            PacketStorageSync pk = out.get(k);
            pk.part = k;
            pk.parts = parts;
            WheelchairMod.network.sendTo(pk, p);
        }
    }

    private static boolean hasStorageOpen(EntityPlayerMP p) {
        return p.openContainer instanceof wheelchair.inventory.ContainerStoragePage
                || p.openContainer instanceof wheelchair.inventory.ContainerEnch;
    }
}
