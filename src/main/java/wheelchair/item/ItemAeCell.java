package wheelchair.item;

import net.minecraft.item.Item;

/**
 * AE bridge cell (AE 存储桥): an AE2 storage cell whose backend is the wheelchair
 * StorageData — items put into an ME network land in the wheelchair storage and
 * vice versa. The AE-visible count of an INF entry is Long.MAX/2 so AE2's own
 * add/subtract (it cannot be short-circuited from outside) can never wrap.
 * Obtainable via /give; the handler wiring lives in wheelchair/ae.
 */
public class ItemAeCell extends Item {

    /** singleton, set in WheelchairMod.init */
    public static ItemAeCell CELL;

    public ItemAeCell() {
        setUnlocalizedName("wheelchair.ae_cell");
        setMaxStackSize(1);
        setTextureName("wheelchair:staff"); // placeholder icon until a cell texture exists
        setCreativeTab(null); // obtainable via /give
    }
}
