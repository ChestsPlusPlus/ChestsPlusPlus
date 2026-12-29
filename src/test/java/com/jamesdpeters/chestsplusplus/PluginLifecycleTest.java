package com.jamesdpeters.chestsplusplus;

import static org.assertj.core.api.Assertions.assertThat;

import com.jamesdpeters.chestsplusplus.testing.PluginTestBase;
import org.junit.jupiter.api.Test;

class PluginLifecycleTest extends PluginTestBase {

    @Test
    void enablesCleanly() {
        assertThat(plugin.isEnabled()).isTrue();
    }

    @Test
    void disablesCleanly() {
        server.getPluginManager().disablePlugin(plugin);

        assertThat(plugin.isEnabled()).isFalse();
    }

    @Test
    void mockServerMatchesTargetApi() {
        assertThat(server.getMinecraftVersion()).isEqualTo("26.3");
    }
}
