package carliber.value;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import net.minecraft.nbt.NBTTagCompound;
import org.junit.Test;

/** 世界时间/天气控制（纯数据层，不碰 World）：命令参数解析、setter 文本、NBT 往返、越界钳制。 */
public class WorldControlTest {

    @Test
    public void timeArgsEnglishAndChinese() {
        assertEquals(WorldControl.TIME_DAY, WorldControl.parseTimeLock("day"));
        assertEquals(WorldControl.TIME_DAY, WorldControl.parseTimeLock(" 白天 "));
        assertEquals(WorldControl.TIME_NIGHT, WorldControl.parseTimeLock("night"));
        assertEquals(WorldControl.TIME_NIGHT, WorldControl.parseTimeLock("永夜"));
        assertEquals(WorldControl.TIME_OFF, WorldControl.parseTimeLock("off"));
        assertEquals(WorldControl.TIME_OFF, WorldControl.parseTimeLock("AUTO"));
        assertEquals(WorldControl.TIME_OFF, WorldControl.parseTimeLock("关"));
        assertEquals(-1, WorldControl.parseTimeLock("bogus"));
        assertEquals(-1, WorldControl.parseTimeLock(null));
    }

    @Test
    public void weatherArgsEnglishAndChinese() {
        assertEquals(WorldControl.WEATHER_CLEAR, WorldControl.parseWeatherLock("clear"));
        assertEquals(WorldControl.WEATHER_CLEAR, WorldControl.parseWeatherLock("晴天"));
        assertEquals(WorldControl.WEATHER_RAIN, WorldControl.parseWeatherLock("Rain"));
        assertEquals(WorldControl.WEATHER_RAIN, WorldControl.parseWeatherLock("下雨"));
        assertEquals(WorldControl.WEATHER_THUNDER, WorldControl.parseWeatherLock("thunder"));
        assertEquals(WorldControl.WEATHER_THUNDER, WorldControl.parseWeatherLock("雷暴"));
        assertEquals(WorldControl.WEATHER_AUTO, WorldControl.parseWeatherLock("auto"));
        assertEquals(WorldControl.WEATHER_AUTO, WorldControl.parseWeatherLock("关"));
        assertEquals(-1, WorldControl.parseWeatherLock("snow"));
        assertEquals(-1, WorldControl.parseWeatherLock(null));
    }

    @Test
    public void settersWithoutWorldUpdateFlagsAndText() {
        WorldControl h = new WorldControl("t_wc_a");
        assertTrue(h.setTimeLock(WorldControl.TIME_DAY, null).contains("day"));
        assertEquals(WorldControl.TIME_DAY, h.dayLock);
        assertTrue(h.setTimeLock(WorldControl.TIME_OFF, null).contains("off"));
        assertEquals(WorldControl.TIME_OFF, h.dayLock);
        assertTrue(h.setWeatherLock(WorldControl.WEATHER_THUNDER, null).contains("thunder"));
        assertEquals(WorldControl.WEATHER_THUNDER, h.weatherLock);
        assertEquals("weather lock: auto", h.setWeatherLock(WorldControl.WEATHER_AUTO, null));
    }

    @Test
    public void nbtRoundtripAndClamp() {
        WorldControl h = new WorldControl("t_wc_b");
        h.dayLock = WorldControl.TIME_NIGHT;
        h.weatherLock = WorldControl.WEATHER_RAIN;
        NBTTagCompound nbt = new NBTTagCompound();
        h.writeToNBT(nbt);

        WorldControl back = new WorldControl("t_wc_b");
        back.readFromNBT(nbt);
        assertEquals(WorldControl.TIME_NIGHT, back.dayLock);
        assertEquals(WorldControl.WEATHER_RAIN, back.weatherLock);

        NBTTagCompound bad = new NBTTagCompound();
        bad.setInteger("dayLock", 99);
        bad.setInteger("weatherLock", -3);
        WorldControl clamped = new WorldControl("t_wc_c");
        clamped.readFromNBT(bad);
        assertEquals(WorldControl.TIME_NIGHT, clamped.dayLock);
        assertEquals(WorldControl.WEATHER_AUTO, clamped.weatherLock);
    }
}
