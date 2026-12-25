package com.yumo233.worldbox.sim.weather;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** {@link WeatherSystem} 的确定性（Item 694 · 658）。 */
class WeatherSystemTest {

    @Test
    void weatherOnIsDeterministicAndReplayable() {
        Weather w1 = WeatherSystem.weatherOn(99L, 5);
        Weather w2 = WeatherSystem.weatherOn(99L, 5);
        assertEquals(w1, w2);
        // 回放一致性：weatherOn 不依赖内部状态。
        WeatherSystem ws = new WeatherSystem();
        assertEquals(w1, ws.onNewDay(99L, 5));
    }

    @Test
    void onNewDayCachesCurrent() {
        WeatherSystem ws = new WeatherSystem();
        Weather w = ws.onNewDay(1L, 0);
        assertEquals(w, ws.current());
        assertEquals(w, ws.onNewDay(1L, 0)); // 幂等
    }

    @Test
    void producesVariedWeatherAcrossDays() {
        boolean sawWet = false;
        for (int d = 0; d < 400; d++) {
            Weather w = WeatherSystem.weatherOn(42L, d);
            if (w.wet()) {
                sawWet = true;
            }
        }
        assertTrue(sawWet, "some day should be wet over 400 days");
    }

    @Test
    void forecastLengthMatchesHorizon() {
        assertEquals(3, WeatherSystem.forecast(5L, 10, 3).length);
    }
}
