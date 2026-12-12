package com.alienwave.settings;

import org.junit.Test;

import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

public class SettingsCatalogTest {

    @Test
    public void hasAllNineUserspaceModules() {
        List<SettingsCatalog.Module> modules = SettingsCatalog.getModules();
        assertEquals(9, modules.size());
        assertNotNull(SettingsCatalog.findModule(SettingsCatalog.ID_NETWORK));
        assertNotNull(SettingsCatalog.findModule(SettingsCatalog.ID_COM_ANDROID));
        assertNotNull(SettingsCatalog.findModule(SettingsCatalog.ID_SYSTEM));
    }

    @Test
    public void filterMatchesKeywordsCaseInsensitively() {
        List<SettingsCatalog.Module> vpn = SettingsCatalog.filterModules("VPN");
        assertEquals(1, vpn.size());
        assertEquals(SettingsCatalog.ID_NETWORK, vpn.get(0).id);

        List<SettingsCatalog.Module> androidData = SettingsCatalog.filterModules("com.android");
        assertEquals(1, androidData.size());
        assertEquals(SettingsCatalog.ID_COM_ANDROID, androidData.get(0).id);
    }

    @Test
    public void searchEntriesFindsDirectUserspaceActions() {
        List<SettingsCatalog.SettingEntry> hits = SettingsCatalog.searchEntries("biometric");
        assertFalse(hits.isEmpty());
        assertEquals(SettingsCatalog.ID_SECURITY, hits.get(0).moduleId);
    }

    @Test
    public void everyNonComAndroidModuleHasEntries() {
        for (SettingsCatalog.Module m : SettingsCatalog.getModules()) {
            if (!SettingsCatalog.ID_COM_ANDROID.equals(m.id)) {
                assertFalse("Expected entries for " + m.id,
                        SettingsCatalog.entriesForModule(m.id).isEmpty());
            }
        }
        assertTrue(SettingsCatalog.entriesForModule(SettingsCatalog.ID_COM_ANDROID).isEmpty());
    }
}
