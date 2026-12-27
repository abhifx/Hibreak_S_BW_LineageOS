/*
 * SPDX-License-Identifier: Apache-2.0
 */
package org.lineageos.hibreak.parts;

/**
 * Settings.System names shared by the app process and KeyHandler (system_server).
 * No resource references here: KeyHandler is loaded without the app's resources.
 * Preference keys in res/xml/*.xml are these names without PREFIX.
 */
final class Keys {
    static final String PREFIX = "hibreak_";

    static final String FRONTLIGHT_ENABLED = PREFIX + "frontlight_enabled"; // 1/0, default 1
    static final String FRONTLIGHT_COLD = PREFIX + "frontlight_cold";       // 0..100, default 60
    static final String FRONTLIGHT_WARM = PREFIX + "frontlight_warm";       // 0..100, default 50
    static final String FRONTLIGHT_WARMTH = PREFIX + "frontlight_warmth";   // legacy 0..100
    // E-ink profile: 0 Default (fast, everyday), 1 Reading (clean refreshes). Default 0.
    static final String EINK_PROFILE = PREFIX + "eink_profile";
    // Per-app profiles "pkg=idx;..." with idx 0 Default, 1 Reading, 2 Default with colours
    // inverted (dark-only apps). Apps without an entry: Reading for known e-readers
    // (Eink.READING_APPS), otherwise the global profile.
    static final String EINK_APP_PROFILES = PREFIX + "eink_app_profiles";
    // Per-app speed mode "pkg=key;..." (key one of Eink.SPEED_MODE_KEYS: hd256, regal, fast,
    // extreme, hyper, a2). Applied while that app is in front unless the global speed mode is
    // set. HD 256 is the 16-level grey mode: the best quality for reading and pictures, at the
    // cost of the slow grey waveform.
    static final String EINK_APP_SPEED_MODES = PREFIX + "eink_app_speed_modes";
    // Advanced manual speed mode, overlapping the profiles while set: "auto" (or missing)
    // follows the profiles; otherwise one of Eink.SPEED_MODE_KEYS (hd256, regal, fast,
    // extreme, hyper, a2). HD 256 is the 16-level grey composer mode plus the vendor's
    // 256-level dither.
    static final String EINK_SPEED_MODE = PREFIX + "eink_speed_mode";
    // Greys in Default (A2), per temperature band: "maxC:l0,...,l15:gamma_x100;..."
    static final String EINK_FAST_MAPS = PREFIX + "eink_fast_maps";
    // Automatic full-clean cadence (vendor.xrz.clean_frequency): number of dirty updates between
    // full cleans; 0 disables automatic cleans. Exposed from the floating panel.
    static final String EINK_CLEAN_FREQUENCY = PREFIX + "clean_frequency";
    // Before the profiles (Defaults version 10 migrates them):
    static final String LEGACY_EINK_MODE = PREFIX + "eink_mode";
    static final String LEGACY_EINK_APP_MODES = PREFIX + "eink_app_modes";
    // Written by the shell, KeyHandler, or the bench (any new value): one full refresh now.
    static final String EINK_REFRESH_REQUEST = PREFIX + "eink_refresh";
    // Written by KeyHandler when user triggers "open_eink_panel": FloatingEinkService toggles.
    static final String EINK_PANEL_TRIGGER = PREFIX + "eink_panel_trigger";

    // Floating E bubble (panel itself can always be opened via QS tile or side key).
    static final String BUBBLE_ENABLED = PREFIX + "bubble_enabled";         // 1/0, default 0
    static final String BUBBLE_X = PREFIX + "bubble_x";
    static final String BUBBLE_Y = PREFIX + "bubble_y";

    // Side key 3-way actions (Screen on / Screen off x Single / Double / Long)
    static final String KEY_F1 = PREFIX + "key_f1";                         // legacy single press
    static final String KEY_F2 = PREFIX + "key_f2";
    static final String KEY_F1_SINGLE = PREFIX + "key_f1_single";
    static final String KEY_F1_DOUBLE = PREFIX + "key_f1_double";
    static final String KEY_F1_LONG = PREFIX + "key_f1_long";
    static final String KEY_F1_OFF_SINGLE = PREFIX + "key_f1_off_single";
    static final String KEY_F1_OFF_DOUBLE = PREFIX + "key_f1_off_double";
    static final String KEY_F1_OFF_LONG = PREFIX + "key_f1_off_long";

    // Sleep screen weather, calendar, and custom photo frame (drawn by SystemUI's EinkSleepScreen).
    static final String SLEEP_WEATHER = PREFIX + "sleep_weather";           // 1/0, default 0
    static final String SLEEP_WEATHER_UNIT = PREFIX + "sleep_weather_unit"; // c/f
    static final String SLEEP_WEATHER_CITY = PREFIX + "sleep_weather_city"; // "lat;lon;name"
    static final String SLEEP_CALENDAR = PREFIX + "sleep_calendar";         // 1/0, default 1
    static final String SLEEP_WEATHER_DATA = PREFIX + "sleep_weather_data";
    static final String SLEEP_CALENDAR_DATA = PREFIX + "sleep_calendar_data";

    static final String SLEEP_PHOTO_ENABLED = PREFIX + "sleep_photo";       // 1/0, default 0
    static final String SLEEP_PHOTO_CYCLE = PREFIX + "sleep_photo_cycle";   // 1/0, default 1
    static final String SLEEP_PHOTO_LOCK_WALL = PREFIX + "sleep_photo_lock_wall"; // 1/0, default 1
    static final String SLEEP_PHOTO_VER = PREFIX + "sleep_photo_ver";       // int counter
    static final String SLEEP_PHOTO_INDEX = PREFIX + "sleep_photo_idx";     // int index
    static final String SLEEP_PHOTO_LIST = PREFIX + "sleep_photo_list";     // filenames separated by ';'
    // Full refresh every time the launcher comes to the front (1/0, default 1).
    static final String HOME_REFRESH = PREFIX + "home_refresh";
    // Carousel interval in minutes ("" or 0 = change on every sleep) and the last change.
    static final String SLEEP_PHOTO_INTERVAL = PREFIX + "sleep_photo_interval";
    static final String SLEEP_PHOTO_LAST = PREFIX + "sleep_photo_last";
    // Quiet hours: no photo change between these hours (-1 or "" = off).
    static final String SLEEP_QUIET_START = PREFIX + "sleep_quiet_start";
    static final String SLEEP_QUIET_END = PREFIX + "sleep_quiet_end";

    static final int DEFAULT_COLD = 60;
    static final int DEFAULT_WARM = 50;
    static final int DEFAULT_WARMTH = 70;
    static final String DEFAULT_FAST_MAPS = "100:0,2,3,5,6,6,7,8,9,9,10,10,11,11,12,15:135";
    static final String DEFAULT_KEY_F1 = "eink_refresh";
    static final String DEFAULT_KEY_F1_SINGLE = "eink_refresh";
    static final String DEFAULT_KEY_F1_DOUBLE = "open_eink_panel";
    static final String DEFAULT_KEY_F1_LONG = "none";
    static final String DEFAULT_KEY_F1_OFF = "none";
    static final String DEFAULT_KEY_F2 = "eink_mode";

    private Keys() {}
}
