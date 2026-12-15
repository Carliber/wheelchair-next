package wheelchair.ae;

import cpw.mods.fml.common.FMLLog;

/**
 * AE2 bridge bootstrap: registers the bridge cell handler on FML init — the
 * same event ae2thing uses. AE2 absent -> a NoClassDefFoundError/IllegalState
 * from the appeng.api stubs is caught and logged; nothing else changes.
 * The appeng.api classes are API stubs (cofh/ic2 precedent): at runtime, with
 * AE2 installed, the real classes win classloading because our jar sorts last.
 */
public final class AeCompat {

    private AeCompat() {
    }

    public static void init() {
        try {
            // 物品注册也仅限 AE2 在场（D 拍板：桥只与 AE2 共同起作用——缺席时零痕迹，
            // 拿不到死物品）；AEApi 先探（类加载探针），成功才注册 cell + item
            appeng.api.AEApi.instance().registries().cell()
                    .addCellHandler(new WheelchairCellHandler());
            wheelchair.item.ItemAeCell.CELL = new wheelchair.item.ItemAeCell();
            cpw.mods.fml.common.registry.GameRegistry.registerItem(
                    wheelchair.item.ItemAeCell.CELL, "ae_cell");
            FMLLog.info("[wheelchair] AE2 bridge cell registered (wheelchair:ae_cell)", new Object[0]);
        } catch (Throwable t) {
            FMLLog.fine("[wheelchair] AE2 not present, bridge cell skipped: %s",
                    new Object[]{String.valueOf(t)});
        }
    }
}
