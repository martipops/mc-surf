package net.martipops.surf.fabric;

import com.terraformersmc.modmenu.api.ConfigScreenFactory;
import com.terraformersmc.modmenu.api.ModMenuApi;
import net.martipops.surf.client.SettingsScreen;

/**
 * Mod Menu's Configure button for mc-surf: the settings screen. Only loaded when Mod Menu is installed (it reads
 * the "modmenu" entrypoint); without it, /surfc changes the same settings.
 */
public final class SurfModMenu implements ModMenuApi {
    @Override
    public ConfigScreenFactory<?> getModConfigScreenFactory() {
        return SettingsScreen::new;
    }
}
