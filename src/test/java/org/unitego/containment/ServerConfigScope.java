package org.unitego.containment;

import com.electronwill.nightconfig.core.CommentedConfig;
import net.neoforged.fml.config.IConfigSpec;
import net.neoforged.neoforge.common.ModConfigSpec;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

final class ServerConfigScope implements AutoCloseable {
	private final ModConfigSpec spec = ContainmentConfig.SPEC;
	private final boolean temporary = !spec.isLoaded();
	private final List<Runnable> restore = new ArrayList<>();

	ServerConfigScope() {
		if (temporary) {
			var data = CommentedConfig.inMemory();
			spec.correct(data);
			var loaded = mock(IConfigSpec.ILoadedConfig.class.getPermittedSubclasses()[0].asSubclass(IConfigSpec.ILoadedConfig.class));
			when(loaded.config()).thenReturn(data);
			spec.acceptConfig(loaded);
		}
	}

	<T> ModConfigSpec.ConfigValue<T> setting(String key, T defaultValue) {
		ModConfigSpec.ConfigValue<T> setting = spec.getValues().get("containment." + key);
		assertEquals(defaultValue, setting.getDefault(), key);
		if (!temporary) {
			var original = setting.get();
			restore.add(() -> setting.set(original));
		}
		setting.set(defaultValue);
		return setting;
	}

	@Override public void close() {
		if (temporary) spec.acceptConfig(null);
		else restore.reversed().forEach(Runnable::run);
	}
}
