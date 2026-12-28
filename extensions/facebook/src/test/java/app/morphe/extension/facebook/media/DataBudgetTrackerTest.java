/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.media;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.content.SharedPreferences;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.time.LocalDate;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Pure JUnit tests (no Robolectric / no Android Context stubs) for {@link DataBudgetTracker}:
 * daily rollovers, mobile vs Wi-Fi attribution, reboot-safe delta tracking via boot count, 31-day
 * history ordering, pruning, resets, baseline persistence, and byte formatting.
 */
public class DataBudgetTrackerTest {
    private static final class FakeCounters implements DataBudgetTracker.Counters {
        long rx;
        long tx;
        int boot = 10;
        boolean metered = true;
        LocalDate day = LocalDate.of(2026, 12, 28);

        @Override public long uidRxBytes() { return rx; }
        @Override public long uidTxBytes() { return tx; }
        @Override public int bootCount(Context context) { return boot; }
        @Override public boolean isMetered(Context context) { return metered; }
        @Override public LocalDate today() { return day; }
    }

    private static final class MemoryPrefs implements SharedPreferences {
        final Map<String, Object> data = new HashMap<>();

        @Override public Map<String, ?> getAll() { return new HashMap<>(data); }
        @Override public String getString(String key, String def) {
            Object v = data.get(key);
            return v instanceof String ? (String) v : def;
        }
        @Override @SuppressWarnings("unchecked")
        public Set<String> getStringSet(String key, Set<String> def) {
            Object v = data.get(key);
            return v instanceof Set ? (Set<String>) v : def;
        }
        @Override public int getInt(String key, int def) {
            Object v = data.get(key);
            return v instanceof Integer ? (Integer) v : def;
        }
        @Override public long getLong(String key, long def) {
            Object v = data.get(key);
            return v instanceof Long ? (Long) v : def;
        }
        @Override public float getFloat(String key, float def) {
            Object v = data.get(key);
            return v instanceof Float ? (Float) v : def;
        }
        @Override public boolean getBoolean(String key, boolean def) {
            Object v = data.get(key);
            return v instanceof Boolean ? (Boolean) v : def;
        }
        @Override public boolean contains(String key) { return data.containsKey(key); }
        @Override public Editor edit() { return new MemoryEditor(data); }
        @Override public void registerOnSharedPreferenceChangeListener(OnSharedPreferenceChangeListener l) { }
        @Override public void unregisterOnSharedPreferenceChangeListener(OnSharedPreferenceChangeListener l) { }
    }

    private static final class MemoryEditor implements SharedPreferences.Editor {
        private final Map<String, Object> target;
        private final Map<String, Object> pending = new HashMap<>();
        private final Set<String> removals = new HashSet<>();
        private boolean clearAll;

        MemoryEditor(Map<String, Object> target) { this.target = target; }

        @Override public SharedPreferences.Editor putString(String key, String value) {
            pending.put(key, value); return this;
        }
        @Override public SharedPreferences.Editor putStringSet(String key, Set<String> values) {
            pending.put(key, values == null ? null : new HashSet<>(values)); return this;
        }
        @Override public SharedPreferences.Editor putInt(String key, int value) {
            pending.put(key, value); return this;
        }
        @Override public SharedPreferences.Editor putLong(String key, long value) {
            pending.put(key, value); return this;
        }
        @Override public SharedPreferences.Editor putFloat(String key, float value) {
            pending.put(key, value); return this;
        }
        @Override public SharedPreferences.Editor putBoolean(String key, boolean value) {
            pending.put(key, value); return this;
        }
        @Override public SharedPreferences.Editor remove(String key) {
            removals.add(key); pending.remove(key); return this;
        }
        @Override public SharedPreferences.Editor clear() {
            clearAll = true; pending.clear(); removals.clear(); return this;
        }
        @Override public boolean commit() { apply(); return true; }
        @Override public void apply() {
            if (clearAll) target.clear();
            for (String key : removals) target.remove(key);
            target.putAll(pending);
        }
    }

    private DataBudgetTracker.Counters realCounters;
    private FakeCounters fake;
    private MemoryPrefs prefs;

    @Before
    public void setUp() {
        realCounters = DataBudgetTracker.counters;
        DataBudgetTracker.resetForTests();
        fake = new FakeCounters();
        DataBudgetTracker.counters = fake;
        prefs = new MemoryPrefs();
    }

    @After
    public void tearDown() {
        DataBudgetTracker.resetForTests();
        DataBudgetTracker.counters = realCounters;
    }

    @Test
    public void formatsBytesCleanly() {
        assertEquals("0 KB", DataBudgetTracker.formatBytes(-50));
        assertEquals("0 KB", DataBudgetTracker.formatBytes(0));
        assertEquals("12 KB", DataBudgetTracker.formatBytes(12_300));
        assertEquals("18.4 MB", DataBudgetTracker.formatBytes(18_400_000));
        assertEquals("1.25 GB", DataBudgetTracker.formatBytes(1_250_000_000));
    }

    @Test
    public void splitsMobileAndWifiDeltasAndTracksTotal() {
        fake.rx = 1_000_000L;
        fake.tx = 200_000L;
        fake.metered = true;
        DataBudgetTracker.startForTests(prefs);
        assertEquals("first run only records baseline", 0L, DataBudgetTracker.todayTotalBytes());

        // Mobile usage: +5 MB down, +1 MB up = 6 MB total.
        fake.rx += 5_000_000L;
        fake.tx += 1_000_000L;
        assertEquals(6_000_000L, DataBudgetTracker.todayTotalBytes());

        // Wi-Fi usage: +10 MB down, +2 MB up = 12 MB total.
        fake.metered = false;
        fake.rx += 10_000_000L;
        fake.tx += 2_000_000L;
        List<DataBudgetTracker.DayUsage> hist = DataBudgetTracker.history(DataBudgetTracker.HISTORY_DAYS);
        assertEquals(31, hist.size());
        DataBudgetTracker.DayUsage today = hist.get(0);
        assertEquals("2026-12-28", today.dayKey);
        assertEquals(15_000_000L, today.rxBytes);
        assertEquals(3_000_000L, today.txBytes);
        assertEquals(6_000_000L, today.mobileBytes);
        assertEquals(12_000_000L, today.wifiBytes);
        assertEquals(18_000_000L, today.totalBytes());
        assertEquals("2026-11-28", hist.get(30).dayKey);
    }

    @Test
    public void ignoresNegativeOrPostRebootDeltas() {
        fake.rx = 10_000_000L;
        fake.tx = 1_000_000L;
        fake.boot = 4;
        DataBudgetTracker.startForTests(prefs);

        fake.rx += 2_000_000L;
        fake.tx += 500_000L;
        assertEquals(2_500_000L, DataBudgetTracker.todayTotalBytes());

        // Reboot resets kernel counters to lower numbers.
        fake.boot = 5;
        fake.rx = 300_000L;
        fake.tx = 50_000L;
        assertEquals("reboot must not corrupt accumulated usage", 2_500_000L, DataBudgetTracker.todayTotalBytes());

        // Subsequent usage after reboot accumulates cleanly.
        fake.rx += 1_000_000L;
        assertEquals(3_500_000L, DataBudgetTracker.todayTotalBytes());
    }

    @Test
    public void rollsOverByDayAndPrunesEntriesOlderThan35Days() {
        prefs.data.put("rx_2026-11-20", 99_000L); // 38 days before Dec 28 -> pruned
        prefs.data.put("wifi_2026-11-20", 99_000L);
        prefs.data.put("rx_2026-12-27", 4_000_000L); // yesterday -> kept
        prefs.data.put("mob_2026-12-27", 4_000_000L);

        fake.rx = 1_000_000L;
        fake.tx = 0L;
        fake.day = LocalDate.of(2026, 12, 27);
        DataBudgetTracker.startForTests(prefs);

        // Next day rollover triggers pruning.
        fake.day = LocalDate.of(2026, 12, 28);
        fake.rx += 2_000_000L;
        List<DataBudgetTracker.DayUsage> hist = DataBudgetTracker.history(DataBudgetTracker.HISTORY_DAYS);
        assertEquals(2_000_000L, hist.get(0).totalBytes());
        assertEquals(4_000_000L, hist.get(1).totalBytes());
        assertTrue("entries older than 35 days must be pruned", !prefs.contains("rx_2026-11-20"));
        assertTrue("entries older than 35 days must be pruned", !prefs.contains("wifi_2026-11-20"));
    }

    @Test
    public void resetAllHistoryClearsAllDaysAndKeepsBaseline() {
        prefs.data.put("rx_2026-12-27", 7_000_000L);
        fake.rx = 2_000_000L;
        fake.tx = 500_000L;
        DataBudgetTracker.startForTests(prefs);
        fake.rx += 1_000_000L;
        assertEquals(1_000_000L, DataBudgetTracker.todayTotalBytes());

        DataBudgetTracker.resetAllHistory();
        List<DataBudgetTracker.DayUsage> hist = DataBudgetTracker.history(DataBudgetTracker.HISTORY_DAYS);
        assertEquals(0L, hist.get(0).totalBytes());
        assertEquals(0L, hist.get(1).totalBytes());

        fake.rx += 500_000L;
        assertEquals(500_000L, DataBudgetTracker.todayTotalBytes());
    }

    @Test
    public void persistsBaselineAndRecoversDayBytesFromPrefs() {
        fake.rx = 1_000_000L;
        fake.tx = 100_000L;
        DataBudgetTracker.startForTests(prefs);
        assertEquals("baseline rx must flush immediately on first run", 1_000_000L, prefs.getLong("last_rx", -1L));

        fake.rx += 3_000_000L;
        DataBudgetTracker.sample();
        // Simulate process restart with stale day_bytes = 0 while rx_<today> is flushed.
        prefs.data.put("day_bytes", 0L);
        DataBudgetTracker.resetForTests();
        DataBudgetTracker.counters = fake;
        DataBudgetTracker.startForTests(prefs);
        assertEquals(3_000_000L, DataBudgetTracker.todayBytes());
    }
}
