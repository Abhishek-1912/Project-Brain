package com.projectbrain.delivery;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;

import org.junit.jupiter.api.Test;

class WorkerSlotsTest {

	@Test
	void oneSlotAllowsOneRunUntilItIsReleased() {
		WorkerSlots slots = new WorkerSlots(WorkerTestProperties.defaults());
		UUID first = UUID.randomUUID();
		UUID second = UUID.randomUUID();

		assertThat(slots.tryAcquire(first)).isTrue();
		assertThat(slots.tryAcquire(second)).isFalse();
		slots.release(second);
		assertThat(slots.tryAcquire(second)).isFalse();
		slots.release(first);
		assertThat(slots.tryAcquire(second)).isTrue();
	}

}
