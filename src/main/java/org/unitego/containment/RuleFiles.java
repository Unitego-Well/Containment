package org.unitego.containment;

import com.google.gson.JsonParser;
import com.mojang.serialization.Codec;
import com.mojang.serialization.JsonOps;
import net.minecraft.resources.FileToIdConverter;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.server.packs.resources.SimplePreparableReloadListener;
import net.minecraft.util.profiling.ProfilerFiller;

import java.io.IOException;
import java.util.HashMap;
import java.util.Map;

abstract class RuleFiles<T> extends SimplePreparableReloadListener<Map<Identifier, T>> {
	private final FileToIdConverter files;
	private final Codec<T> codec;

	RuleFiles(String path, Codec<T> codec) {
		files = FileToIdConverter.json(Containment.ID + "/" + path);
		this.codec = codec;
	}

	@Override
	protected final Map<Identifier, T> prepare(ResourceManager manager, ProfilerFiller profiler) {
		var rules = new HashMap<Identifier, T>();
		for (var entry : files.listMatchingResources(manager).entrySet()) {
			try (var reader = entry.getValue().openAsReader()) {
				var rule = codec.parse(JsonOps.INSTANCE, JsonParser.parseReader(reader)).getOrThrow();
				rules.put(files.fileToId(entry.getKey()), rule);
			} catch (IOException | RuntimeException failure) {
				throw new IllegalArgumentException("Invalid containment rule " + entry.getKey(), failure);
			}
		}
		return Map.copyOf(rules);
	}
}
