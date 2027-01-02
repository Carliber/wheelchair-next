package carliber.value;

import cpw.mods.fml.common.registry.GameRegistry;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;

import java.util.HashMap;
import java.util.Map;

/**
 * Item-uid codec: {@link #key(Item)} = the storage uid base ("modid:name", damage-agnostic) and
 * {@link #getItem(String)} = its reverse lookup (used by StorageData re-hydration, the client
 * mirror and /carliber bot give).
 *
 * The equivalent-exchange pricing that used to live here (seed table + fixed-point propagation)
 * was removed (user call 2026-12-30): nothing in the gameplay path ever read a price — the only
 * consumer was the /carliber dump debug export. The class name stays to avoid touching callers.
 */
public final class PriceRegistry {

    /** key: "modid:name" (damage-agnostic) -> Item */
    private static final Map<String, Item> keyIndex = new HashMap<String, Item>();

    public static String key(ItemStack s) {
        return s == null || s.getItem() == null ? null : key(s.getItem());
    }

    public static String key(Item i) {
        String n = null;
        try { n = (String) Item.itemRegistry.getNameForObject(i); } catch (Throwable ignored) {}
        if (n == null) {
            try {
                GameRegistry.UniqueIdentifier u = GameRegistry.findUniqueIdentifierFor(i);
                n = u == null ? null : u.modId + ":" + u.name;
            } catch (Throwable ignored) {}
        }
        return n == null ? String.valueOf(System.identityHashCode(i)) : n;
    }

    /** (Re)build the uid -> Item index. Called at init on both sides. */
    public static void build() {
        keyIndex.clear();
        for (Object o : Item.itemRegistry) {
            Item it = (Item) o;
            keyIndex.put(key(it), it);
        }
    }

    public static Item getItem(String key) {
        return keyIndex.get(key);
    }
}
