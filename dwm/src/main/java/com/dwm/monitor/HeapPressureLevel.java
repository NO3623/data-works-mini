package com.dwm.monitor;

public enum HeapPressureLevel {
    /** 探针关闭或不可达：不阻塞只读派发。 */
    UNKNOWN(false),
    NORMAL(false),
    /** 堆压力比 > 0.75 持续 5 分钟：告警，但不停止派发。 */
    WARN(false),
    /** 堆压力比 > 0.90：停止派发只读任务，写任务不受影响。 */
    CRITICAL(true);

    private final boolean blocksReadDispatch;

    HeapPressureLevel(boolean blocksReadDispatch) {
        this.blocksReadDispatch = blocksReadDispatch;
    }

    public boolean blocksReadDispatch() {
        return blocksReadDispatch;
    }
}
