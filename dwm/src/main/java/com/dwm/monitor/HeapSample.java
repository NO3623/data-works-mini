package com.dwm.monitor;

/** HS2 堆内存采样；available=false 表示不可达/超时/无有效数据，调用方按 UNKNOWN 降级且不阻塞派发。 */
public record HeapSample(boolean available, long heapUsed, long heapMax, String reason) {

    public static HeapSample unknown(String reason) {
        return new HeapSample(false, 0L, 0L, reason == null ? "堆压力未知" : reason);
    }

    public static HeapSample of(long heapUsed, long heapMax) {
        if (heapMax <= 0 || heapUsed < 0) {
            return unknown("无法获取有效堆内存数据");
        }
        return new HeapSample(true, heapUsed, heapMax, null);
    }

    public double ratio() {
        if (!available || heapMax <= 0) {
            return Double.NaN;
        }
        return (double) heapUsed / (double) heapMax;
    }
}
