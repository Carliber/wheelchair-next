package wheelchair.client;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import com.sun.net.httpserver.HttpServer;
import cpw.mods.fml.common.FMLCommonHandler;
import cpw.mods.fml.common.FMLLog;
import cpw.mods.fml.common.eventhandler.SubscribeEvent;
import cpw.mods.fml.common.gameevent.TickEvent;
import cpw.mods.fml.relauncher.Side;
import cpw.mods.fml.relauncher.SideOnly;
import net.minecraft.client.Minecraft;
import net.minecraft.util.ScreenShotHelper;

import java.io.File;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.Queue;

/**
 * Local-only HTTP debug bridge (trimmed port of the old-tree DebugBridge):
 * /state, /chat?msg= (run a command as the player), /join?name= (enter a test
 * world, creating it creative+cheats), /screenshot (vanilla screenshot to
 * <gameDir>/screenshots, path returned). Enabled by the marker file
 * config/wheelchair_debug.enable under the game dir (dev: eclipse/).
 */
@SideOnly(Side.CLIENT)
public class DebugBridge {
    private static final Queue<Runnable> tasks = new ConcurrentLinkedQueue<Runnable>();
    /** every request must be POST with X-Wheelchair-Token (file config/wheelchair_debug.token) */
    private static String token;

    public static boolean enabled() {
        try {
            return new java.io.File(Minecraft.getMinecraft().mcDataDir,
                    "config/wheelchair_debug.enable").exists();
        } catch (Throwable t) {
            return false;
        }
    }

    public static void start() {
        try {
            token = loadOrCreateToken();
            HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 8123), 0);
            server.createContext("/", new HttpHandler() {
                public void handle(HttpExchange ex) {
                    DebugBridge.handle(ex);
                }
            });
            server.setExecutor(null);
            server.start();
            FMLLog.info("[wheelchair] debug bridge listening on 127.0.0.1:8123 (token in config/wheelchair_debug.token)", new Object[0]);
            FMLCommonHandler.instance().bus().register(new DebugBridge());
        } catch (Throwable t) {
            FMLLog.warning("[wheelchair] debug bridge failed to start: %s",
                    new Object[]{String.valueOf(t)});
        }
    }

    @SubscribeEvent
    public void onClientTick(TickEvent.ClientTickEvent e) {
        if (e.phase != TickEvent.Phase.END) return;
        Runnable r;
        while ((r = tasks.poll()) != null) {
            try {
                r.run();
            } catch (Throwable t) {
                FMLLog.warning("[wheelchair] bridge task failed: %s", new Object[]{String.valueOf(t)});
            }
        }
    }

    private static String loadOrCreateToken() {
        try {
            File f = new File(Minecraft.getMinecraft().mcDataDir, "config/wheelchair_debug.token");
            if (f.exists()) {
                java.io.FileInputStream in = new java.io.FileInputStream(f);
                try {
                    java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
                    byte[] buf = new byte[256];
                    int n;
                    while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
                    String s = new String(bos.toByteArray(), "UTF-8").trim();
                    if (s.length() > 0) return s;
                } finally {
                    in.close();
                }
            }
            String t = java.util.UUID.randomUUID().toString();
            f.getParentFile().mkdirs();
            java.io.FileOutputStream out = new java.io.FileOutputStream(f);
            try {
                out.write(t.getBytes("UTF-8"));
            } finally {
                out.close();
            }
            return t;
        } catch (Throwable t) {
            return java.util.UUID.randomUUID().toString();
        }
    }

    private static void handle(HttpExchange ex) {
        String resp = "{}";
        try {
            if (!"POST".equalsIgnoreCase(ex.getRequestMethod())) {
                respond(ex, 405, "{\"error\":\"POST only\"}");
                return;
            }
            String tk = ex.getRequestHeaders().getFirst("X-Wheelchair-Token");
            if (token == null || tk == null || !token.equals(tk)) {
                respond(ex, 403, "{\"error\":\"bad token\"}");
                return;
            }
            String path = ex.getRequestURI().getPath();
            Map<String, String> q = query(ex.getRequestURI().getRawQuery());
            final Minecraft mc = Minecraft.getMinecraft();
            if (path.equals("/state")) {
                resp = "{\"screen\":\"" + (mc.currentScreen == null ? "none"
                        : mc.currentScreen.getClass().getSimpleName()) + "\""
                        + ",\"world\":" + (mc.theWorld != null) + "}";
            } else if (path.equals("/chat")) {
                final String msg = q.containsKey("msg") ? q.get("msg") : "";
                tasks.add(new Runnable() {
                    public void run() {
                        if (mc.thePlayer != null) mc.thePlayer.sendChatMessage(msg);
                    }
                });
                resp = "{\"queued\":true}";
            } else if (path.equals("/join")) {
                final String name = q.containsKey("name") ? q.get("name") : "dbg";
                if (mc.theWorld != null) {
                    resp = "{\"error\":\"already in world\"}";
                } else {
                    tasks.add(new Runnable() {
                        public void run() {
                            mc.launchIntegratedServer(name, name,
                                    new net.minecraft.world.WorldSettings(0,
                                            net.minecraft.world.WorldSettings.GameType.CREATIVE,
                                            true, false,
                                            net.minecraft.world.WorldType.DEFAULT).enableCommands());
                        }
                    });
                    resp = "{\"queued\":true}";
                }
            } else if (path.equals("/useentity")) {
                // dev hook: 发 C02UseEntity INTERACT 包给服务端 —— 与真实鼠标右键实体同路径
                // （NetHandlerPlayServer.processRightClickEntity → interactWith → itemInteractionForEntity）。
                // 目标 = 玩家 6 格内最近生物。
                final Minecraft mc2 = mc;
                tasks.add(new Runnable() {
                    public void run() {
                        if (mc2.thePlayer == null || mc2.theWorld == null) return;
                        net.minecraft.entity.Entity best = null;
                        double bd = 36.0D;
                        for (Object o : mc2.theWorld.loadedEntityList) {
                            if (!(o instanceof net.minecraft.entity.EntityLivingBase)) continue;
                            net.minecraft.entity.Entity e = (net.minecraft.entity.Entity) o;
                            if (e == mc2.thePlayer || e.isDead) continue;
                            double d = e.getDistanceSqToEntity(mc2.thePlayer);
                            if (d < bd) { bd = d; best = e; }
                        }
                        if (best != null) {
                            mc2.thePlayer.sendQueue.addToSendQueue(
                                    new net.minecraft.network.play.client.C02PacketUseEntity(
                                            best,
                                            net.minecraft.network.play.client.C02PacketUseEntity.Action.INTERACT));
                        }
                    }
                });
                resp = "{\"queued\":true}";
            } else if (path.equals("/closegui")) {
                // dev hook: 关掉当前 GUI（如 join 后自动弹出的暂停菜单，会卡住命令处理）
                final Minecraft mc3 = mc;
                tasks.add(new Runnable() {
                    public void run() {
                        mc3.displayGuiScreen(null);
                    }
                });
                resp = "{\"closed\":true}";
            } else if (path.equals("/screenshot")) {
                final File dir = new File(".");
                final String name = "shot_" + System.currentTimeMillis() + ".png";
                tasks.add(new Runnable() {
                    public void run() {
                        ScreenShotHelper.saveScreenshot(dir, name,
                                mc.displayWidth, mc.displayHeight, mc.getFramebuffer());
                    }
                });
                resp = "{\"saved\":\"" + new File(new File(dir, "screenshots"), name).getAbsolutePath() + "\"}";
            } else {
                resp = "{\"endpoints\":[\"/state\",\"/chat?msg=\",\"/join?name=\",\"/useentity\",\"/closegui\",\"/screenshot\"]}";
            }
            ex.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
            byte[] b = resp.getBytes("UTF-8");
            ex.sendResponseHeaders(200, b.length);
            OutputStream os = ex.getResponseBody();
            os.write(b);
            os.close();
        } catch (Throwable t) {
            try {
                byte[] b = ("{\"error\":\"" + t + "\"}").getBytes("UTF-8");
                ex.sendResponseHeaders(500, b.length);
                OutputStream os = ex.getResponseBody();
                os.write(b);
                os.close();
            } catch (Throwable ignored) {
            }
        }
    }

    private static void respond(HttpExchange ex, int code, String body) throws java.io.IOException {
        ex.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
        byte[] b = body.getBytes("UTF-8");
        ex.sendResponseHeaders(code, b.length);
        OutputStream os = ex.getResponseBody();
        os.write(b);
        os.close();
    }

    private static Map<String, String> query(String raw) {
        Map<String, String> m = new TreeMap<String, String>();
        if (raw == null) return m;
        for (String pair : raw.split("&")) {
            int eq = pair.indexOf('=');
            if (eq <= 0) continue;
            try {
                m.put(pair.substring(0, eq), URLDecoder.decode(pair.substring(eq + 1), "UTF-8"));
            } catch (Throwable ignored) {
            }
        }
        return m;
    }
}
