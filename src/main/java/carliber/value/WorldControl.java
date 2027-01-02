package carliber.value;

import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.World;
import net.minecraft.world.WorldSavedData;
import net.minecraft.world.storage.WorldInfo;
import net.minecraftforge.common.DimensionManager;
import cpw.mods.fml.common.FMLCommonHandler;
import cpw.mods.fml.common.eventhandler.SubscribeEvent;
import cpw.mods.fml.common.gameevent.TickEvent;

/**
 * 世界时间与天气锁定 (T559): 全局单份 WorldSavedData (overworld perWorldStorage,
 * AccelHub law)。两条独立锁：
 *  - dayLock    : 0 off / 1 永昼 (固定 DAY_TIME=1000) / 2 永夜 (固定 NIGHT_TIME=18000)
 *  - weatherLock: 0 auto / 1 晴 / 2 雨 / 3 雷暴
 * 每 server tick (START) 在主世界强制写 worldTime 与 WorldInfo 天气状态；天气靠把
 * rainTime/thunderTime 每 tick 拉满 (LOCK_TICKS) —— vanilla updateWeatherBody 的
 * 翻转条件是倒计时到 0，永远到不了。切回 auto 时把倒计时恢复成正常量级
 * (12000 / 6000) 让自然循环接管。
 */
public final class WorldControl extends WorldSavedData {

    public static final String KEY = "carliber.worldctl";
    /** /time set day 的值（上午，光照充足） */
    public static final int DAY_TIME = 1000;
    /** 午夜（怪物生成、可睡觉） */
    public static final int NIGHT_TIME = 18000;
    private static final int LOCK_TICKS = 1000000;
    private static final int RESUME_RAIN_TICKS = 12000;
    private static final int RESUME_THUNDER_TICKS = 6000;

    public static final int TIME_OFF = 0, TIME_DAY = 1, TIME_NIGHT = 2;
    public static final int WEATHER_AUTO = 0, WEATHER_CLEAR = 1, WEATHER_RAIN = 2, WEATHER_THUNDER = 3;
    public static final String[] TIME_NAMES = {"off", "day", "night"};
    public static final String[] WEATHER_NAMES = {"auto", "clear", "rain", "thunder"};

    public int dayLock;
    public int weatherLock;

    public WorldControl(String key) {
        super(key);
    }

    /** overworld copy (AccelHub law) */
    public static WorldControl get() {
        World w0 = DimensionManager.getWorld(0);
        if (w0 == null) return null;
        WorldControl h = (WorldControl) w0.perWorldStorage.loadData(WorldControl.class, KEY);
        if (h == null) {
            h = new WorldControl(KEY);
            w0.perWorldStorage.setData(KEY, h);
        }
        return h;
    }

    // ---------------- command args (pure, unit tested) ----------------

    /** "/carliber time <arg>" → TIME_* ; -1 = unknown (English + 中文别名) */
    public static int parseTimeLock(String s) {
        if (s == null) return -1;
        s = s.trim().toLowerCase(java.util.Locale.ROOT);
        if (s.equals("day") || s.equals("日") || s.equals("白天") || s.equals("永昼")) return TIME_DAY;
        if (s.equals("night") || s.equals("夜") || s.equals("夜晚") || s.equals("永夜")) return TIME_NIGHT;
        if (s.equals("off") || s.equals("auto") || s.equals("none") || s.equals("关") || s.equals("取消")) return TIME_OFF;
        return -1;
    }

    /** "/carliber weather <arg>" → WEATHER_* ; -1 = unknown */
    public static int parseWeatherLock(String s) {
        if (s == null) return -1;
        s = s.trim().toLowerCase(java.util.Locale.ROOT);
        if (s.equals("clear") || s.equals("sun") || s.equals("sunny") || s.equals("晴") || s.equals("晴天")) return WEATHER_CLEAR;
        if (s.equals("rain") || s.equals("rainy") || s.equals("雨") || s.equals("下雨")) return WEATHER_RAIN;
        if (s.equals("thunder") || s.equals("storm") || s.equals("雷暴") || s.equals("雷雨")) return WEATHER_THUNDER;
        if (s.equals("auto") || s.equals("off") || s.equals("none") || s.equals("关") || s.equals("自动")) return WEATHER_AUTO;
        return -1;
    }

    // ---------------- setters (apply immediately when a world is given) ----------------

    /** @param w overworld (null = only store the flag; the next tick applies it) */
    public String setTimeLock(int mode, World w) {
        dayLock = mode;
        markDirty();
        if (w != null) applyTime(w);
        if (mode == TIME_DAY) return "time lock: day (worldTime fixed " + DAY_TIME + ")";
        if (mode == TIME_NIGHT) return "time lock: night (worldTime fixed " + NIGHT_TIME + ")";
        return "time lock: off (daylight cycle resumes)";
    }

    public String setWeatherLock(int mode, World w) {
        weatherLock = mode;
        markDirty();
        if (w != null) {
            if (mode == WEATHER_AUTO) resumeWeather(w);
            else applyWeather(w, mode);
        }
        return "weather lock: " + WEATHER_NAMES[Math.max(0, Math.min(WEATHER_NAMES.length - 1, mode))];
    }

    // ---------------- tick engine (server thread) ----------------

    private void applyTime(World w) {
        if (dayLock == TIME_DAY) w.setWorldTime(DAY_TIME);
        else if (dayLock == TIME_NIGHT) w.setWorldTime(NIGHT_TIME);
    }

    private static void applyWeather(World w, int mode) {
        WorldInfo wi = w.getWorldInfo();
        if (mode == WEATHER_CLEAR) {
            wi.setRaining(false);
            wi.setThundering(false);
        } else if (mode == WEATHER_RAIN) {
            wi.setRaining(true);
            wi.setThundering(false);
        } else { // WEATHER_THUNDER
            wi.setRaining(true);
            wi.setThundering(true);
        }
        wi.setRainTime(LOCK_TICKS);
        wi.setThunderTime(LOCK_TICKS);
    }

    /** 切回 auto：把被拉满的倒计时恢复成正常量级，自然循环接管 */
    private static void resumeWeather(World w) {
        WorldInfo wi = w.getWorldInfo();
        if (wi.getRainTime() > RESUME_RAIN_TICKS) wi.setRainTime(RESUME_RAIN_TICKS);
        if (wi.getThunderTime() > RESUME_THUNDER_TICKS) wi.setThunderTime(RESUME_THUNDER_TICKS);
    }

    public void tick() {
        if (dayLock == TIME_OFF && weatherLock == WEATHER_AUTO) return;
        MinecraftServer srv = MinecraftServer.getServer();
        if (srv == null || srv.worldServers == null || srv.worldServers[0] == null) return;
        World w = srv.worldServers[0];
        if (dayLock != TIME_OFF) applyTime(w);
        if (weatherLock != WEATHER_AUTO) applyWeather(w, weatherLock);
    }

    // ---------------- NBT ----------------

    @Override
    public void readFromNBT(NBTTagCompound nbt) {
        dayLock = clamp(nbt.getInteger("dayLock"), 0, 2);
        weatherLock = clamp(nbt.getInteger("weatherLock"), 0, 3);
    }

    @Override
    public void writeToNBT(NBTTagCompound nbt) {
        nbt.setInteger("dayLock", dayLock);
        nbt.setInteger("weatherLock", weatherLock);
    }

    private static int clamp(int v, int lo, int hi) {
        return v < lo ? lo : (v > hi ? hi : v);
    }

    // ---------------- tick-bus install (AccelHub law) ----------------

    public static void install() {
        FMLCommonHandler.instance().bus().register(new WorldControl("tickbus"));
    }

    @SubscribeEvent
    public void onServerTick(TickEvent.ServerTickEvent e) {
        if (e.phase != TickEvent.Phase.START) return;
        WorldControl h = get();
        if (h == null) return;
        h.tick();
    }
}
