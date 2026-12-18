package com.dwm.execution;

/**
 * 只读任务派发保护扩展点（由 monitor 模块实现，避免 execution 反向依赖 monitor）。
 * 返回 false 时调度器跳过该只读任务并保留队列；写任务不受影响；实现缺失时默认放行。
 */
public interface ReadDispatchGuard {

    boolean allowReadDispatch(ExecutionTask task);
}
