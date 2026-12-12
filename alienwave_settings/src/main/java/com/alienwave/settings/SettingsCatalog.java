package com.alienwave.settings;

import android.content.Intent;
import android.os.Build;
import android.provider.Settings;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * Static registry of Android userspace settings modules and intent targets
 * operating strictly within Android's public permission boundary.
 */
public final class SettingsCatalog {

    public static final String ID_NETWORK = "network";
    public static final String ID_DEVICES = "devices";
    public static final String ID_APPS = "apps";
    public static final String ID_COM_ANDROID = "comandroid";
    public static final String ID_DISPLAY_SOUND = "display_sound";
    public static final String ID_BATTERY_STORAGE = "battery_storage";
    public static final String ID_SECURITY = "security";
    public static final String ID_ACCESSIBILITY = "accessibility";
    public static final String ID_SYSTEM = "system";

    public static final class Module {
        public final String id;
        public final String title;
        public final String meta;
        public final String keywords;

        public Module(String id, String title, String meta, String keywords) {
            this.id = id;
            this.title = title;
            this.meta = meta;
            this.keywords = keywords;
        }
    }

    public static final class SettingEntry {
        public final String moduleId;
        public final String title;
        public final String subtitle;
        public final String action;
        public final boolean requiresPackageUri;

        public SettingEntry(String moduleId, String title, String subtitle, String action, boolean requiresPackageUri) {
            this.moduleId = moduleId;
            this.title = title;
            this.subtitle = subtitle;
            this.action = action;
            this.requiresPackageUri = requiresPackageUri;
        }
    }

    private static final List<Module> MODULES = Collections.unmodifiableList(Arrays.asList(
            new Module(ID_NETWORK, "01 Network & Connectivity", "Wi-Fi, Mobile, Airplane, VPN, DNS",
                    "wifi cellular data hotspot tether airplane vpn private dns network roaming"),
            new Module(ID_DEVICES, "02 Connected Devices", "Bluetooth, NFC, Cast, Print, Wireless",
                    "bluetooth nfc cast display print wireless devices"),
            new Module(ID_APPS, "03 Apps & Notifications", "All Apps, Defaults, DND, Special Access",
                    "apps notifications defaults listener dnd write_settings usage overlay unknown battery optimization"),
            new Module(ID_COM_ANDROID, "04 com.android.* Data", "Packages, Cache, Storage, Settings Tables",
                    "com.android settings systemui phone documentsui cache data storage clear force stop"),
            new Module(ID_DISPLAY_SOUND, "05 Display & Sound", "Brightness, Timeout, Volumes, Haptics",
                    "brightness screen timeout rotate night display sound volume ring media alarm vibrate dnd"),
            new Module(ID_BATTERY_STORAGE, "06 Battery & Storage", "Power Telemetry, Saver, Internal Disk",
                    "battery power saver usage internal storage memory card disk"),
            new Module(ID_SECURITY, "07 Security & Privacy", "Lock Screen, Biometrics, Location, Privacy",
                    "security privacy lock fingerprint biometric location permissions credentials"),
            new Module(ID_ACCESSIBILITY, "08 Accessibility & Input", "Captions, Keyboards, Locale, Voice",
                    "accessibility captions keyboard input method language locale dictionary voice"),
            new Module(ID_SYSTEM, "09 System & Accounts", "Accounts, Date, Device Info, Dev Options",
                    "accounts sync date time device info webview developer options build about")
    ));

    private static final List<SettingEntry> ENTRIES = Collections.unmodifiableList(buildEntries());

    private SettingsCatalog() {
    }

    private static List<SettingEntry> buildEntries() {
        List<SettingEntry> list = new ArrayList<>();

        // 01 Network & Connectivity
        list.add(new SettingEntry(ID_NETWORK, "Wi-Fi & Internet Panel", "Quick connectivity sheet",
                resolveInternetPanelAction(), false));
        list.add(new SettingEntry(ID_NETWORK, "Wi-Fi Settings", "Saved networks and Wi-Fi",
                Settings.ACTION_WIFI_SETTINGS, false));
        list.add(new SettingEntry(ID_NETWORK, "Wireless & Networks", "Tethering, VPN, DNS",
                Settings.ACTION_WIRELESS_SETTINGS, false));
        list.add(new SettingEntry(ID_NETWORK, "Mobile Network", "Carrier and cellular options",
                Settings.ACTION_NETWORK_OPERATOR_SETTINGS, false));
        list.add(new SettingEntry(ID_NETWORK, "Data Roaming", "Cellular roaming preferences",
                Settings.ACTION_DATA_ROAMING_SETTINGS, false));
        list.add(new SettingEntry(ID_NETWORK, "Airplane Mode", "Radio master switch",
                Settings.ACTION_AIRPLANE_MODE_SETTINGS, false));
        list.add(new SettingEntry(ID_NETWORK, "VPN Settings", "Configured VPN profiles",
                Settings.ACTION_VPN_SETTINGS, false));
        list.add(new SettingEntry(ID_NETWORK, "Unrestricted Data Access", "Background data for this app",
                Settings.ACTION_IGNORE_BACKGROUND_DATA_RESTRICTIONS_SETTINGS, true));

        // 02 Connected Devices
        list.add(new SettingEntry(ID_DEVICES, "Bluetooth", "Paired devices and discovery",
                Settings.ACTION_BLUETOOTH_SETTINGS, false));
        list.add(new SettingEntry(ID_DEVICES, "NFC & Contactless", "NFC toggle and payments",
                Settings.ACTION_NFC_SETTINGS, false));
        list.add(new SettingEntry(ID_DEVICES, "NFC Sharing", "Beam and share settings",
                Settings.ACTION_NFCSHARING_SETTINGS, false));
        list.add(new SettingEntry(ID_DEVICES, "Cast & Wireless Display", "Screen mirroring targets",
                Settings.ACTION_CAST_SETTINGS, false));
        list.add(new SettingEntry(ID_DEVICES, "Printing", "System print services",
                Settings.ACTION_PRINT_SETTINGS, false));
        list.add(new SettingEntry(ID_DEVICES, "Physical Keyboard", "Hardware keyboard layouts",
                Settings.ACTION_HARD_KEYBOARD_SETTINGS, false));

        // 03 Apps & Notifications
        list.add(new SettingEntry(ID_APPS, "Installed Apps", "App list and permissions",
                Settings.ACTION_APPLICATION_SETTINGS, false));
        list.add(new SettingEntry(ID_APPS, "All Applications", "System and user packages",
                Settings.ACTION_MANAGE_ALL_APPLICATIONS_SETTINGS, false));
        list.add(new SettingEntry(ID_APPS, "Default Apps", "Browser, dialer, launcher",
                Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS, false));
        list.add(new SettingEntry(ID_APPS, "Notification Listeners", "Apps reading notifications",
                Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS, false));
        list.add(new SettingEntry(ID_APPS, "Do Not Disturb Access", "Apps controlling DND policy",
                Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS, false));
        list.add(new SettingEntry(ID_APPS, "Modify System Settings", "Grant WRITE_SETTINGS access",
                Settings.ACTION_MANAGE_WRITE_SETTINGS, true));
        list.add(new SettingEntry(ID_APPS, "Usage Data Access", "Grant PACKAGE_USAGE_STATS",
                Settings.ACTION_USAGE_ACCESS_SETTINGS, false));
        list.add(new SettingEntry(ID_APPS, "Display Over Other Apps", "Overlay permission",
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION, true));
        list.add(new SettingEntry(ID_APPS, "Install Unknown Apps", "Unknown APK sources",
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, true));
        list.add(new SettingEntry(ID_APPS, "Battery Optimization", "Unrestricted background apps",
                Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS, false));

        // 05 Display & Sound
        list.add(new SettingEntry(ID_DISPLAY_SOUND, "Display Settings", "Wallpaper, font, sleep",
                Settings.ACTION_DISPLAY_SETTINGS, false));
        list.add(new SettingEntry(ID_DISPLAY_SOUND, "Night Light", "Warm screen schedule",
                Settings.ACTION_NIGHT_DISPLAY_SETTINGS, false));
        list.add(new SettingEntry(ID_DISPLAY_SOUND, "Volume Panel", "Quick audio streams sheet",
                resolveVolumePanelAction(), false));
        list.add(new SettingEntry(ID_DISPLAY_SOUND, "Sound & Vibration", "Ringtones and alerts",
                Settings.ACTION_SOUND_SETTINGS, false));

        // 06 Battery & Storage
        list.add(new SettingEntry(ID_BATTERY_STORAGE, "Battery Usage", "Power consumption breakdown",
                Intent.ACTION_POWER_USAGE_SUMMARY, false));
        list.add(new SettingEntry(ID_BATTERY_STORAGE, "Battery Saver", "Power saving schedule",
                Settings.ACTION_BATTERY_SAVER_SETTINGS, false));
        list.add(new SettingEntry(ID_BATTERY_STORAGE, "Internal Storage", "Files, apps, system space",
                Settings.ACTION_INTERNAL_STORAGE_SETTINGS, false));
        list.add(new SettingEntry(ID_BATTERY_STORAGE, "External / SD Storage", "Removable storage volume",
                Settings.ACTION_MEMORY_CARD_SETTINGS, false));

        // 07 Security & Privacy
        list.add(new SettingEntry(ID_SECURITY, "Security & Screen Lock", "PIN, pattern, encryption",
                Settings.ACTION_SECURITY_SETTINGS, false));
        list.add(new SettingEntry(ID_SECURITY, "Biometric Enroll", "Fingerprint or face unlock",
                resolveBiometricAction(), false));
        list.add(new SettingEntry(ID_SECURITY, "Privacy", "Diagnostics and privacy controls",
                Settings.ACTION_PRIVACY_SETTINGS, false));
        list.add(new SettingEntry(ID_SECURITY, "Location", "GPS and location services",
                Settings.ACTION_LOCATION_SOURCE_SETTINGS, false));

        // 08 Accessibility & Input
        list.add(new SettingEntry(ID_ACCESSIBILITY, "Accessibility", "Screen readers and contrast",
                Settings.ACTION_ACCESSIBILITY_SETTINGS, false));
        list.add(new SettingEntry(ID_ACCESSIBILITY, "Captions", "System subtitle style",
                Settings.ACTION_CAPTIONING_SETTINGS, false));
        list.add(new SettingEntry(ID_ACCESSIBILITY, "On-Screen Keyboards", "Active IMEs and input",
                Settings.ACTION_INPUT_METHOD_SETTINGS, false));
        list.add(new SettingEntry(ID_ACCESSIBILITY, "Languages & Locale", "System language order",
                Settings.ACTION_LOCALE_SETTINGS, false));
        list.add(new SettingEntry(ID_ACCESSIBILITY, "Personal Dictionary", "Custom spell words",
                Settings.ACTION_USER_DICTIONARY_SETTINGS, false));
        list.add(new SettingEntry(ID_ACCESSIBILITY, "Voice Input", "Speech recognition engine",
                Settings.ACTION_VOICE_INPUT_SETTINGS, false));

        // 09 System & Accounts
        list.add(new SettingEntry(ID_SYSTEM, "Accounts & Sync", "Manage signed-in accounts",
                Settings.ACTION_SYNC_SETTINGS, false));
        list.add(new SettingEntry(ID_SYSTEM, "Add Account", "Provision new account",
                Settings.ACTION_ADD_ACCOUNT, false));
        list.add(new SettingEntry(ID_SYSTEM, "Date & Time", "Timezone and 24-hour clock",
                Settings.ACTION_DATE_SETTINGS, false));
        list.add(new SettingEntry(ID_SYSTEM, "About Phone", "Model, build, Android version",
                Settings.ACTION_DEVICE_INFO_SETTINGS, false));
        list.add(new SettingEntry(ID_SYSTEM, "WebView Implementation", "System web renderer",
                Settings.ACTION_WEBVIEW_SETTINGS, false));
        list.add(new SettingEntry(ID_SYSTEM, "Developer Options", "USB debugging and animations",
                Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS, false));
        list.add(new SettingEntry(ID_SYSTEM, "Android System Settings", "Fallback OS settings root",
                Settings.ACTION_SETTINGS, false));

        return list;
    }

    private static String resolveInternetPanelAction() {
        if (Build.VERSION.SDK_INT >= 29) {
            return Settings.Panel.ACTION_INTERNET_CONNECTIVITY;
        }
        return Settings.ACTION_WIFI_SETTINGS;
    }

    private static String resolveVolumePanelAction() {
        if (Build.VERSION.SDK_INT >= 29) {
            return Settings.Panel.ACTION_VOLUME;
        }
        return Settings.ACTION_SOUND_SETTINGS;
    }

    private static String resolveBiometricAction() {
        if (Build.VERSION.SDK_INT >= 30) {
            return Settings.ACTION_BIOMETRIC_ENROLL;
        }
        return Settings.ACTION_SECURITY_SETTINGS;
    }

    public static List<Module> getModules() {
        return MODULES;
    }

    public static Module findModule(String id) {
        for (Module m : MODULES) {
            if (m.id.equals(id)) {
                return m;
            }
        }
        return null;
    }

    public static List<Module> filterModules(String query) {
        String q = normalize(query);
        if (q.isEmpty()) {
            return MODULES;
        }
        List<Module> result = new ArrayList<>();
        for (Module m : MODULES) {
            String hay = (m.title + " " + m.meta + " " + m.keywords).toLowerCase(Locale.US);
            if (hay.contains(q)) {
                result.add(m);
            }
        }
        return result;
    }

    public static List<SettingEntry> entriesForModule(String moduleId) {
        List<SettingEntry> result = new ArrayList<>();
        for (SettingEntry entry : ENTRIES) {
            if (entry.moduleId.equals(moduleId)) {
                result.add(entry);
            }
        }
        return result;
    }

    public static List<SettingEntry> searchEntries(String query) {
        String q = normalize(query);
        if (q.isEmpty()) {
            return Collections.emptyList();
        }
        List<SettingEntry> result = new ArrayList<>();
        for (SettingEntry entry : ENTRIES) {
            String hay = (entry.title + " " + entry.subtitle + " " + entry.action).toLowerCase(Locale.US);
            if (hay.contains(q)) {
                result.add(entry);
            }
        }
        return result;
    }

    public static String normalize(String s) {
        return s == null ? "" : s.trim().toLowerCase(Locale.US);
    }
}
