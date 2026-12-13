package org.unitego.containment;

import com.sun.management.ThreadMXBean;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import org.unitego.lobecorp.integration.HeadlessTestServer;
import org.unitego.seedoflight.api.transform.LcTransform;
import org.unitego.seedoflight.api.virtual.VirtualSpace;

import java.lang.management.ManagementFactory;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Locale;

import static org.junit.jupiter.api.Assertions.*;

@Tag("virtual-load")
class VirtualLoadTest {
	private static final int ROOTS = 256;
	private static final int CHILDREN = 16;
	private static final int WARMUP = 200;
	private static final int SAMPLES = 600;
	private long visits;
	private long checksum;

	@Test @Timeout(180)
	void mixedHierarchy(@TempDir Path directory) throws Exception {
		try (var server = HeadlessTestServer.start(directory)) {
			server.loadTickingChunk(BlockPos.ZERO);
			var space = VirtualSpace.of(server.overworld());
			assertEquals(0, space.size());
			int lifetime = WARMUP + SAMPLES + 1;
			for (int index = 0; index < ROOTS; index++) {
				boolean moving = index % 4 == 0;
				var parent = space.spawn(LcTransform.identity(), lifetime, () -> true, node -> {
					if (moving) node.moveTo(new Vec3(node.age(), 0, 0));
					return true;
				});
				for (int child = 0; child < CHILDREN; child++) {
					parent.attach(LcTransform.identity(), lifetime, node -> {
						visits++;
						checksum += (long) node.world().position().x;
						return true;
					});
				}
			}
			var bean = assertInstanceOf(ThreadMXBean.class, ManagementFactory.getThreadMXBean());
			assertTrue(bean.isThreadAllocatedMemoryEnabled());
			var collectors = ManagementFactory.getGarbageCollectorMXBeans();
			var durations = new long[SAMPLES];
			server.tick(WARMUP);
			long collections = collectors.stream().mapToLong(pool -> pool.getCollectionCount()).sum();
			long bytes = bean.getCurrentThreadAllocatedBytes();
			for (int sample = 0; sample < SAMPLES; sample++) {
				server.tick(1);
				var times = server.getTickTimesNanos();
				durations[sample] = times[server.getTickCount() % times.length];
			}
			bytes = bean.getCurrentThreadAllocatedBytes() - bytes;
			collections = collectors.stream().mapToLong(pool -> pool.getCollectionCount()).sum() - collections;
			long ticks = WARMUP + SAMPLES;
			assertEquals(ticks * ROOTS * CHILDREN, visits);
			assertEquals(ticks * (ticks + 1) / 2 * (ROOTS / 4) * CHILDREN, checksum);
			assertEquals(ROOTS * (CHILDREN + 1), space.size());
			server.tick(1);
			assertEquals(0, space.size());
			Arrays.sort(durations);
			assertTrue(durations[0] > 0);
			System.out.printf(Locale.ROOT, "VIRTUAL samples=%d meanMs=%.4f p95Ms=%.4f p99Ms=%.4f bytesPerTick=%d gc=%d checksum=%d%n",
					SAMPLES, Arrays.stream(durations).average().orElseThrow() / 1e6, durations[SAMPLES * 95 / 100 - 1] / 1e6,
					durations[SAMPLES * 99 / 100 - 1] / 1e6, bytes / SAMPLES, collections, checksum);
		}
	}
}
