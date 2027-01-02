package carliber.client;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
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
import net.minecraft.client.gui.GuiButton;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.client.gui.ScaledResolution;
import net.minecraft.util.ScreenShotHelper;

import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * Local-only HTTP debug bridge (POST + X-Carliber-Token).
 * Endpoints:
 *  /state /chat?msg= /join?name= /useentity /closegui
 *  /screenshot [?scale=1..4] [&raw=1] (raw=1 returns PNG bytes)
 *  /ui/click?x=&y=&button=0 [&gui=1] [&text=按钮文字]
 *  /input/key?key=<name|char>  (GUI keyTyped; in-world raw keys unsupported on 1.7.10)
 *  /macro (JSON body {"steps":[{"op":...}],"sheet":true})
 *      ops: click(x,y,button,gui,text) / key(key) / cmd(cmd) / wait(ms) / shot(label)
 * Enabled by config/carliber_debug.enable under the game dir (dev: eclipse/).
 * Client-thread work runs through the tasks queue drained on ClientTickEvent.
 */
@SideOnly(Side.CLIENT)
public class DebugBridge {
    private static final Queue<Runnable> tasks = new ConcurrentLinkedQueue<Runnable>();
    /** every request must be POST with X-Carliber-Token (file config/carliber_debug.token) */
    private static String token;

    public static boolean enabled() {
        try {
            return new java.io.File(Minecraft.getMinecraft().mcDataDir,
                    "config/carliber_debug.enable").exists();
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
            FMLLog.info("[carliber] debug bridge listening on 127.0.0.1:8123 (token in config/carliber_debug.token)", new Object[0]);
            FMLCommonHandler.instance().bus().register(new DebugBridge());
        } catch (Throwable t) {
            FMLLog.warning("[carliber] debug bridge failed to start: %s",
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
                FMLLog.warning("[carliber] bridge task failed: %s", new Object[]{String.valueOf(t)});
            }
        }
    }

    private static String loadOrCreateToken() {
        try {
            File f = new File(Minecraft.getMinecraft().mcDataDir, "config/carliber_debug.token");
            if (f.exists()) {
                FileInputStream in = new FileInputStream(f);
                try {
                    ByteArrayOutputStream bos = new ByteArrayOutputStream();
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
            FileOutputStream out = new FileOutputStream(f);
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

    // ------------------------------------------------------------------ client-thread job

    private static abstract class ClientJob implements Runnable {
        volatile JsonObject result;
        final CountDownLatch done = new CountDownLatch(1);

        abstract JsonObject work() throws Throwable;

        public void run() {
            try {
                result = work();
            } catch (Throwable t) {
                result = jsonError(String.valueOf(t));
            } finally {
                done.countDown();
            }
        }
    }

    /** Queue the job onto the client tick queue and wait (HTTP thread blocks, client thread never does). */
    private static JsonObject runOnClient(ClientJob job, long timeoutMs) {
        tasks.add(job);
        try {
            if (!job.done.await(timeoutMs, TimeUnit.MILLISECONDS)) {
                return jsonError("timeout waiting for client tick (" + timeoutMs + "ms)");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return jsonError("interrupted");
        }
        return job.result != null ? job.result : jsonError("no result");
    }

    // ------------------------------------------------------------------ json helpers

    private static JsonObject jsonOk() {
        JsonObject o = new JsonObject();
        o.addProperty("ok", true);
        return o;
    }

    private static JsonObject jsonError(String msg) {
        JsonObject o = new JsonObject();
        o.addProperty("ok", false);
        o.addProperty("error", msg);
        return o;
    }

    private static void mergeOk(JsonObject into, JsonObject from) {
        if (from == null) return;
        if (from.has("ok")) into.addProperty("ok", from.get("ok").getAsBoolean());
        if (from.has("error")) into.addProperty("error", from.get("error").getAsString());
    }

    private static String fieldStr(JsonObject o, String key, String def) {
        if (o == null || !o.has(key) || o.get(key).isJsonNull()) return def;
        try {
            return o.get(key).getAsString();
        } catch (Throwable t) {
            return def;
        }
    }

    private static int fieldInt(JsonObject o, String key, int def) {
        if (o == null || !o.has(key) || o.get(key).isJsonNull()) return def;
        try {
            return o.get(key).getAsInt();
        } catch (Throwable t) {
            return def;
        }
    }

    private static int clamp(int v, int lo, int hi) {
        return v < lo ? lo : (v > hi ? hi : v);
    }

    private static int parseInt(String s, int def) {
        if (s == null) return def;
        try {
            return Integer.parseInt(s.trim());
        } catch (Throwable t) {
            return def;
        }
    }

    private static String respondJsonStr(JsonObject o) {
        return o == null ? "{}" : o.toString();
    }

    // ------------------------------------------------------------------ request dispatch

    private static void handle(HttpExchange ex) {
        try {
            if (!"POST".equalsIgnoreCase(ex.getRequestMethod())) {
                respond(ex, 405, jsonError("POST only").toString());
                return;
            }
            String tk = ex.getRequestHeaders().getFirst("X-Carliber-Token");
            if (token == null || tk == null || !token.equals(tk)) {
                respond(ex, 403, jsonError("bad token").toString());
                return;
            }
            String path = ex.getRequestURI().getPath();
            Map<String, String> q = query(ex.getRequestURI().getRawQuery());
            final Minecraft mc = Minecraft.getMinecraft();
            if (path.equals("/state")) {
                respond(ex, 200, stateJson().toString());
            } else if (path.equals("/chat")) {
                final String msg = q.containsKey("msg") ? q.get("msg") : "";
                tasks.add(new Runnable() {
                    public void run() {
                        if (mc.thePlayer != null) mc.thePlayer.sendChatMessage(msg);
                    }
                });
                respond(ex, 200, "{\"queued\":true}");
            } else if (path.equals("/join")) {
                final String name = q.containsKey("name") ? q.get("name") : "dbg";
                if (mc.theWorld != null) {
                    respond(ex, 200, jsonError("already in world").toString());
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
                    respond(ex, 200, "{\"queued\":true}");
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
                respond(ex, 200, "{\"queued\":true}");
            } else if (path.equals("/closegui")) {
                final Minecraft mc3 = mc;
                tasks.add(new Runnable() {
                    public void run() {
                        mc3.displayGuiScreen(null);
                    }
                });
                respond(ex, 200, "{\"closed\":true}");
            } else if (path.equals("/ui/click")) {
                respond(ex, 200, uiClick(q).toString());
            } else if (path.equals("/input/key") || path.equals("/input/tap")) {
                respond(ex, 200, inputKey(q).toString());
            } else if (path.equals("/screenshot")) {
                handleScreenshot(ex, q);
            } else if (path.equals("/macro")) {
                handleMacro(ex);
            } else {
                respond(ex, 200,
                        "{\"endpoints\":[\"/state\",\"/chat?msg=\",\"/join?name=\",\"/useentity\",\"/closegui\","
                        + "\"/screenshot?scale=&raw=\",\"/ui/click?x=&y=&button=&gui=&text=\","
                        + "\"/input/key?key=\",\"/macro\"]}");
            }
        } catch (Throwable t) {
            try {
                respond(ex, 500, jsonError(String.valueOf(t)).toString());
            } catch (Throwable ignored) {
            }
        }
    }

    private static JsonObject stateJson() {
        Minecraft mc = Minecraft.getMinecraft();
        JsonObject o = jsonOk();
        o.addProperty("screen", mc.currentScreen == null ? "none"
                : mc.currentScreen.getClass().getSimpleName());
        o.addProperty("world", mc.theWorld != null);
        try {
            ScaledResolution sr = new ScaledResolution(mc, mc.displayWidth, mc.displayHeight);
            o.addProperty("guiScale", sr.getScaleFactor());
            o.addProperty("canvasW", sr.getScaledWidth());
            o.addProperty("canvasH", sr.getScaledHeight());
        } catch (Throwable t) {
            // scale probe is best-effort; never fail /state on it
        }
        return o;
    }

    // ------------------------------------------------------------------ /ui/click

    private static JsonObject uiClick(final Map<String, String> q) {
        final int x = parseInt(q.get("x"), 0);
        final int y = parseInt(q.get("y"), 0);
        final int button = parseInt(q.get("button"), 0);
        final boolean gui = "1".equals(q.get("gui")) || "true".equalsIgnoreCase(q.get("gui"));
        final String text = q.containsKey("text") ? q.get("text") : null;
        return runOnClient(new ClientJob() {
            JsonObject work() throws Throwable {
                Minecraft mc = Minecraft.getMinecraft();
                GuiScreen screen = mc.currentScreen;
                if (screen == null) return jsonError("no screen");
                int scale = new ScaledResolution(mc, mc.displayWidth, mc.displayHeight).getScaleFactor();
                int gx;
                int gy;
                if (text != null) {
                    int[] center = findButtonCenter(screen, text);
                    if (center == null) return jsonError("button not found: " + text);
                    gx = center[0];
                    gy = center[1];
                } else if (gui) {
                    gx = x;
                    gy = y;
                } else {
                    gx = x / scale;
                    gy = y / scale;
                }
                Method m = findMethod(screen, new String[]{"mouseClicked", "func_73864_a"},
                        new Class[]{Integer.TYPE, Integer.TYPE, Integer.TYPE});
                if (m == null) return jsonError("GuiScreen.mouseClicked not found");
                m.invoke(screen, Integer.valueOf(gx), Integer.valueOf(gy), Integer.valueOf(button));
                JsonObject out = jsonOk();
                out.addProperty("clicked", true);
                out.addProperty("guiX", gx);
                out.addProperty("guiY", gy);
                out.addProperty("scale", scale);
                out.addProperty("button", button);
                if (text != null) out.addProperty("text", text);
                return out;
            }
        }, 5000L);
    }

    /** Vanilla GuiButton lookup by displayString (custom self-drawn carliber buttons are not in buttonList; use x/y for those). */
    private static int[] findButtonCenter(GuiScreen screen, String text) {
        try {
            Field f = findField(screen.getClass(), new String[]{"buttonList", "field_146292_n"});
            if (f == null) return null;
            f.setAccessible(true);
            Object val = f.get(screen);
            if (!(val instanceof List)) return null;
            String want = stripColor(text);
            List list = (List) val;
            for (int i = 0; i < list.size(); i++) {
                Object o = list.get(i);
                if (!(o instanceof GuiButton)) continue;
                GuiButton b = (GuiButton) o;
                if (b.displayString == null) continue;
                if (want.equalsIgnoreCase(stripColor(b.displayString))) {
                    return new int[]{b.xPosition + b.width / 2, b.yPosition + b.height / 2};
                }
            }
        } catch (Throwable t) {
            return null;
        }
        return null;
    }

    private static String stripColor(String s) {
        if (s == null) return "";
        return s.replaceAll("\u00a7.", "");
    }

    private static Method findMethod(Object target, String[] names, Class[] params) {
        for (Class c = target.getClass(); c != null && c != Object.class; c = c.getSuperclass()) {
            Method[] ms = c.getDeclaredMethods();
            for (int i = 0; i < ms.length; i++) {
                Method m = ms[i];
                if (!Arrays.equals(m.getParameterTypes(), params)) continue;
                for (int j = 0; j < names.length; j++) {
                    if (m.getName().equals(names[j])) {
                        m.setAccessible(true);
                        return m;
                    }
                }
            }
        }
        return null;
    }

    private static Field findField(Class<?> start, String[] names) {
        for (Class c = start; c != null && c != Object.class; c = c.getSuperclass()) {
            Field[] fs = c.getDeclaredFields();
            for (int i = 0; i < fs.length; i++) {
                for (int j = 0; j < names.length; j++) {
                    if (fs[i].getName().equals(names[j])) return fs[i];
                }
            }
        }
        return null;
    }

    // ------------------------------------------------------------------ /input/key

    private static JsonObject inputKey(final Map<String, String> q) {
        final String key = q.containsKey("key") ? q.get("key") : "";
        return runOnClient(new ClientJob() {
            JsonObject work() throws Throwable {
                Minecraft mc = Minecraft.getMinecraft();
                GuiScreen screen = mc.currentScreen;
                if (screen == null) return jsonError("no screen: in-world raw keys unsupported on 1.7.10");
                char ch = charOf(key);
                int code = keyCodeOf(key);
                Method m = findMethod(screen, new String[]{"keyTyped", "func_73869_a"},
                        new Class[]{Character.TYPE, Integer.TYPE});
                if (m == null) return jsonError("GuiScreen.keyTyped not found");
                m.invoke(screen, Character.valueOf(ch), Integer.valueOf(code));
                JsonObject out = jsonOk();
                out.addProperty("key", key);
                out.addProperty("char", String.valueOf(ch));
                out.addProperty("code", code);
                return out;
            }
        }, 5000L);
    }

    /** LWJGL (1.7.10) key codes for common keys; numeric strings pass through. */
    private static int keyCodeOf(String name) {
        String k = name == null ? "" : name.trim().toLowerCase();
        if (k.equals("esc") || k.equals("escape")) return 1;
        if (k.equals("back") || k.equals("backspace")) return 14;
        if (k.equals("tab")) return 15;
        if (k.equals("enter") || k.equals("return")) return 28;
        if (k.equals("space")) return 57;
        if (k.equals("shift")) return 42;
        if (k.equals("ctrl")) return 29;
        if (k.equals("up")) return 200;
        if (k.equals("down")) return 208;
        if (k.equals("left")) return 203;
        if (k.equals("right")) return 205;
        String letters = "abcdefghijklmnopqrstuvwxyz";
        int li = letters.indexOf(k);
        if (li >= 0) {
            int[] codes = {30, 48, 46, 32, 18, 33, 34, 35, 23, 36, 37, 38, 50, 49,
                    24, 25, 16, 19, 31, 20, 22, 47, 17, 45, 21, 44};
            return codes[li];
        }
        String digits = "1234567890";
        int di = digits.indexOf(k);
        if (di >= 0) return 2 + di;
        try {
            return Integer.parseInt(k);
        } catch (Throwable t) {
            return 0;
        }
    }

    private static char charOf(String name) {
        if (name == null) return 0;
        String k = name.trim().toLowerCase();
        if (k.equals("space")) return ' ';
        if (k.equals("enter") || k.equals("return")) return '\r';
        if (k.equals("tab")) return '\t';
        if (k.equals("back") || k.equals("backspace")) return '\b';
        if (name.length() == 1) return name.charAt(0);
        return 0;
    }

    // ------------------------------------------------------------------ /screenshot

    private static void handleScreenshot(HttpExchange ex, Map<String, String> q) throws Exception {
        final int scale = clamp(parseInt(q.get("scale"), 1), 1, 4);
        final boolean raw = "1".equals(q.get("raw")) || "true".equalsIgnoreCase(q.get("raw"));
        final String name = "shot_" + System.currentTimeMillis() + ".png";
        final File dir = new File(".");
        final File out = new File(new File(dir, "screenshots"), name);
        final BufferedImage[] imgRef = new BufferedImage[1];
        JsonObject res = runOnClient(new ClientJob() {
            JsonObject work() throws Throwable {
                Minecraft mc = Minecraft.getMinecraft();
                ScreenShotHelper.saveScreenshot(dir, name, mc.displayWidth, mc.displayHeight,
                        mc.getFramebuffer());
                JsonObject o = jsonOk();
                o.addProperty("saved", out.getAbsolutePath());
                BufferedImage img = null;
                if (out.exists()) {
                    try {
                        img = ImageIO.read(out);
                    } catch (Throwable t) {
                        img = null;
                    }
                }
                if (img != null) {
                    o.addProperty("width", img.getWidth());
                    o.addProperty("height", img.getHeight());
                    if (scale > 1) {
                        BufferedImage small = scaleImage(img, scale);
                        File sf = new File(out.getParentFile(),
                                name.substring(0, name.length() - 4) + "_s" + scale + ".png");
                        ImageIO.write(small, "png", sf);
                        o.addProperty("scaled", sf.getAbsolutePath());
                        img = small;
                    }
                    imgRef[0] = img;
                } else {
                    o.addProperty("ok", false);
                    o.addProperty("error", "screenshot file missing");
                }
                return o;
            }
        }, 8000L);
        if (raw) {
            BufferedImage img = imgRef[0];
            if (img == null) {
                respond(ex, 500, jsonError("screenshot capture failed").toString());
                return;
            }
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            ImageIO.write(img, "png", bos);
            respondBytes(ex, 200, "image/png", bos.toByteArray());
        } else {
            respond(ex, 200, res.toString());
        }
    }

    private static BufferedImage scaleImage(BufferedImage src, int factor) {
        int w = Math.max(1, src.getWidth() / Math.max(1, factor));
        int h = Math.max(1, src.getHeight() / Math.max(1, factor));
        BufferedImage dst = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = dst.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
        g.drawImage(src, 0, 0, w, h, null);
        g.dispose();
        return dst;
    }

    // ------------------------------------------------------------------ /macro

    private static void handleMacro(HttpExchange ex) throws Exception {
        String body = readBody(ex);
        JsonObject root;
        try {
            root = new JsonParser().parse(body).getAsJsonObject();
        } catch (Throwable t) {
            respond(ex, 400, jsonError("macro body must be JSON: {\"steps\":[...]}").toString());
            return;
        }
        final JsonArray steps = root.has("steps") && root.get("steps").isJsonArray()
                ? root.getAsJsonArray("steps") : new JsonArray();
        final boolean wantSheet = !root.has("sheet") || root.get("sheet").getAsBoolean();
        final long ts = System.currentTimeMillis();
        final File framesDir = new File(new File("."), "screenshots");
        if (!framesDir.exists()) framesDir.mkdirs();
        final JsonArray executed = new JsonArray();
        final JsonArray frames = new JsonArray();
        final List images = new ArrayList();
        final List labels = new ArrayList();

        for (int si = 0; si < steps.size(); si++) {
            JsonElement el = steps.get(si);
            if (!el.isJsonObject()) continue;
            JsonObject step = el.getAsJsonObject();
            String op = fieldStr(step, "op", "wait").toLowerCase();
            JsonObject log = new JsonObject();
            log.addProperty("op", op);
            try {
                if (op.equals("wait")) {
                    long ms = fieldInt(step, "ms", 200);
                    if (ms < 0) ms = 0;
                    if (ms > 10000) ms = 10000;
                    Thread.sleep(ms);
                    log.addProperty("ok", true);
                } else if (op.equals("cmd") || op.equals("command")) {
                    final String cmd = fieldStr(step, "cmd", "");
                    JsonObject inner = runOnClient(new ClientJob() {
                        JsonObject work() {
                            Minecraft mc = Minecraft.getMinecraft();
                            if (mc.thePlayer == null) return jsonError("no player");
                            mc.thePlayer.sendChatMessage(cmd);
                            JsonObject o = jsonOk();
                            o.addProperty("sent", true);
                            return o;
                        }
                    }, 5000L);
                    mergeOk(log, inner);
                    log.addProperty("cmd", cmd);
                } else if (op.equals("click")) {
                    Map<String, String> cq = new TreeMap<String, String>();
                    if (step.has("text") && !step.get("text").isJsonNull()) cq.put("text", step.get("text").getAsString());
                    if (step.has("x")) cq.put("x", String.valueOf(fieldInt(step, "x", 0)));
                    if (step.has("y")) cq.put("y", String.valueOf(fieldInt(step, "y", 0)));
                    if (step.has("button")) cq.put("button", String.valueOf(fieldInt(step, "button", 0)));
                    if (step.has("gui") && step.get("gui").getAsBoolean()) cq.put("gui", "1");
                    JsonObject inner = uiClick(cq);
                    mergeOk(log, inner);
                    if (inner.has("guiX")) log.addProperty("guiX", inner.get("guiX").getAsInt());
                    if (inner.has("guiY")) log.addProperty("guiY", inner.get("guiY").getAsInt());
                    if (inner.has("error")) log.addProperty("error", inner.get("error").getAsString());
                } else if (op.equals("key") || op.equals("tap") || op.equals("press")) {
                    final Map<String, String> kq = new TreeMap<String, String>();
                    kq.put("key", fieldStr(step, "key", ""));
                    JsonObject inner = inputKey(kq);
                    mergeOk(log, inner);
                    log.addProperty("key", fieldStr(step, "key", ""));
                } else if (op.equals("shot") || op.equals("screenshot")) {
                    final String label = fieldStr(step, "label", "frame-" + (frames.size() + 1));
                    final String shotName = "macro_" + ts + "_"
                            + pad2(frames.size() + 1) + "-" + safeName(label) + ".png";
                    final File ffile = new File(framesDir, shotName);
                    final BufferedImage[] ref = new BufferedImage[1];
                    JsonObject inner = runOnClient(new ClientJob() {
                        JsonObject work() throws Throwable {
                            Minecraft mc = Minecraft.getMinecraft();
                            ScreenShotHelper.saveScreenshot(new File("."), shotName,
                                    mc.displayWidth, mc.displayHeight, mc.getFramebuffer());
                            if (!ffile.exists()) return jsonError("screenshot missing");
                            ref[0] = ImageIO.read(ffile);
                            JsonObject o = jsonOk();
                            o.addProperty("path", ffile.getAbsolutePath());
                            return o;
                        }
                    }, 8000L);
                    mergeOk(log, inner);
                    if (ref[0] != null) {
                        images.add(ref[0]);
                        labels.add(label);
                        JsonObject fr = new JsonObject();
                        fr.addProperty("label", label);
                        fr.addProperty("path", ffile.getAbsolutePath());
                        frames.add(fr);
                        log.addProperty("path", ffile.getAbsolutePath());
                    }
                } else {
                    log.addProperty("ok", false);
                    log.addProperty("error", "unsupported op: " + op);
                }
            } catch (Throwable t) {
                log.addProperty("ok", false);
                log.addProperty("error", String.valueOf(t));
            }
            executed.add(log);
        }

        JsonObject out = jsonOk();
        out.add("steps", executed);
        out.add("frames", frames);
        if (wantSheet && images.size() > 0) {
            BufferedImage sheet = composeSheet(images, labels);
            File sf = new File(framesDir, "macro_" + ts + "_sheet.png");
            ImageIO.write(sheet, "png", sf);
            out.addProperty("sheet", sf.getAbsolutePath());
        }
        respond(ex, 200, out.toString());
    }

    private static String pad2(int n) {
        return n < 10 ? "0" + n : String.valueOf(n);
    }

    private static String safeName(String label) {
        String s = label == null ? "" : label.replaceAll("[^A-Za-z0-9._-]", "_");
        if (s.length() == 0) return "frame";
        if (s.length() > 40) s = s.substring(0, 40);
        return s;
    }

    /** Composite macro frames into one labelled grid image so the whole sequence can be judged at a glance. */
    private static BufferedImage composeSheet(List images, List labels) {
        int n = images.size();
        int cols = n <= 1 ? 1 : (n <= 4 ? 2 : 3);
        int rows = (n + cols - 1) / cols;
        int maxW = 0;
        int maxH = 0;
        for (int i = 0; i < n; i++) {
            BufferedImage img = (BufferedImage) images.get(i);
            if (img.getWidth() > maxW) maxW = img.getWidth();
            if (img.getHeight() > maxH) maxH = img.getHeight();
        }
        int pad = 4;
        int labelH = 14;
        int cellW = maxW;
        int cellH = maxH + labelH;
        BufferedImage sheet = new BufferedImage(cols * (cellW + pad) + pad,
                rows * (cellH + pad) + pad, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = sheet.createGraphics();
        g.setColor(new Color(20, 20, 20));
        g.fillRect(0, 0, sheet.getWidth(), sheet.getHeight());
        g.setFont(new Font("SansSerif", Font.PLAIN, 11));
        for (int i = 0; i < n; i++) {
            int cx = pad + (i % cols) * (cellW + pad);
            int cy = pad + (i / cols) * (cellH + pad);
            g.setColor(Color.WHITE);
            g.drawString(String.valueOf(labels.get(i)), cx + 2, cy + 11);
            g.drawImage((BufferedImage) images.get(i), cx, cy + labelH, null);
        }
        g.dispose();
        return sheet;
    }

    // ------------------------------------------------------------------ io helpers

    private static String readBody(HttpExchange ex) throws java.io.IOException {
        InputStream in = ex.getRequestBody();
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        byte[] buf = new byte[4096];
        int n;
        while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
        return new String(bos.toByteArray(), "UTF-8");
    }

    private static void respond(HttpExchange ex, int code, String body) throws java.io.IOException {
        ex.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
        byte[] b = body.getBytes("UTF-8");
        ex.sendResponseHeaders(code, b.length);
        OutputStream os = ex.getResponseBody();
        os.write(b);
        os.close();
    }

    private static void respondBytes(HttpExchange ex, int code, String contentType, byte[] b)
            throws java.io.IOException {
        ex.getResponseHeaders().set("Content-Type", contentType);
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
