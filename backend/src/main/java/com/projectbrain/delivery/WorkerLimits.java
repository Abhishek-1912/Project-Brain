package com.projectbrain.delivery;

/** Applied to every worker. Local Docker cannot cap disk on every setup; see the local worker guide. */
record WorkerLimits(int timeSeconds, double cpus, long memoryBytes, long diskBytes) {
}
