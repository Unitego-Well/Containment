package org.unitego.containment;

final class WorkClock {
	private static final double ROUNDING_TOLERANCE = 1.0e-9;
	private int duration;
	private int ticksAtCurrentSpeed;
	private double previousProgress;

	WorkClock(int duration) {
		this.duration = duration;
	}

	boolean finishing(int currentDuration) {
		return progress() + 1.0 / currentDuration >= 1 - ROUNDING_TOLERANCE;
	}

	int offset(int index, int count) {
		int elapsed = (int) Math.floor(progress() * duration + ROUNDING_TOLERANCE);
		return elapsed - duration * (index + 1) / (count + 1);
	}

	void advance(int currentDuration) {
		if (currentDuration != duration) {
			previousProgress = progress();
			ticksAtCurrentSpeed = 0;
			duration = currentDuration;
		}
		if (progress() < 1 - ROUNDING_TOLERANCE) {
			ticksAtCurrentSpeed++;
		}
	}

	int boxesDue(int total) {
		if (previousProgress == 0) {
			return (int) ((long) ticksAtCurrentSpeed * total / duration);
		}
		return Math.min(total, (int) Math.floor(progress() * total + ROUNDING_TOLERANCE));
	}

	private double progress() {
		return previousProgress + (double) ticksAtCurrentSpeed / duration;
	}
}
