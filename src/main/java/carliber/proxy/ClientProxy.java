package carliber.proxy;

import cpw.mods.fml.client.registry.ClientRegistry;
import cpw.mods.fml.common.FMLCommonHandler;
import net.minecraft.client.settings.KeyBinding;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.world.World;
import net.minecraft.client.gui.GuiScreen;
import org.lwjgl.input.Keyboard;

public class ClientProxy extends CommonProxy {
    public static KeyBinding terminalKey;

    @Override
    public void preInit() {
        // client-thread hop for S->C packet work (mirror of ServerTaskQueue)
        FMLCommonHandler.instance().bus().register(new carliber.client.ClientTaskQueue());
        terminalKey = new KeyBinding("key.carliber.terminal", Keyboard.KEY_O, "key.categories.carliber");
        ClientRegistry.registerKeyBinding(terminalKey);
        FMLCommonHandler.instance().bus().register(new carliber.client.KeybindHandler());
        if (carliber.client.DebugBridge.enabled()) carliber.client.DebugBridge.start();
        // world-space mark highlight (energy marks: green glow / translucent red)
        carliber.client.MarkRenderHandler.install();
    }

    @Override
    public Object getClientGuiElement(int id, EntityPlayer p, World w, int x, int y, int z) {
        if (id == 0) {
            int rows = Math.max(3, Math.min(10, x));
            return new carliber.client.GuiStoragePage(
                    new carliber.inventory.ContainerStoragePage(p.inventory, rows), rows);
        }
        if (id == 4) {
            int rows = Math.max(3, Math.min(10, x));
            return new carliber.client.GuiEnchPage(
                    new carliber.inventory.ContainerEnch(p.inventory, rows), rows);
        }
        if (id == 5) {
            int rows = Math.max(3, Math.min(10, x));
            return new carliber.client.GuiStaffPage(
                    new carliber.inventory.ContainerStaff(p.inventory), rows);
        }
        if (id == 6) {
            int rows = Math.max(3, Math.min(10, x));
            return new carliber.client.GuiEnergyPage(
                    new carliber.inventory.ContainerEnergy(p.inventory, rows), rows);
        }
        if (id == 7) {
            int rows = Math.max(3, Math.min(10, x));
            return new carliber.client.GuiAccelPage(
                    new carliber.inventory.ContainerAccel(p.inventory, rows), rows);
        }
        return null;
    }

    @Override
    public void postInit() {
        carliber.client.GuiStoragePage.installBigCountRendererPublic();
    }
}
