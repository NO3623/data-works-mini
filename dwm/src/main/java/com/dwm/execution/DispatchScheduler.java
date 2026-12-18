package com.dwm.execution;

import com.dwm.common.ClockProvider;
import com.dwm.config.DwmProperties;
import com.dwm.team.TeamMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.task.TaskExecutor;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** FIFO per team, round-robin across teams, four-level quota gate. */
@Component
@ConditionalOnProperty(prefix = "dwm.scheduler", name = "enabled", havingValue = "true", matchIfMissing = true)
public class DispatchScheduler {

    private static final Logger log = LoggerFactory.getLogger(DispatchScheduler.class);

    private final ExecutionTaskMapper taskMapper;
    private final TeamMapper teamMapper;
    private final ExecutionWorker worker;
    private final TaskExecutor executor;
    private final ClockProvider clockProvider;
    private final DwmProperties properties;
    private final ReadDispatchGuard readDispatchGuard;

    /** 测试与旧调用方兼容：无堆压力保护时全部放行。 */
    public DispatchScheduler(ExecutionTaskMapper taskMapper,
                             TeamMapper teamMapper,
                             ExecutionWorker worker,
                             @Qualifier("executionTaskExecutor") TaskExecutor executor,
                             ClockProvider clockProvider,
                             DwmProperties properties) {
        this(taskMapper, teamMapper, worker, executor, clockProvider, properties, (ReadDispatchGuard) null);
    }

    /** 显式传入保护实现（测试用）。 */
    public DispatchScheduler(ExecutionTaskMapper taskMapper,
                             TeamMapper teamMapper,
                             ExecutionWorker worker,
                             @Qualifier("executionTaskExecutor") TaskExecutor executor,
                             ClockProvider clockProvider,
                             DwmProperties properties,
                             ReadDispatchGuard readDispatchGuard) {
        this.taskMapper = taskMapper;
        this.teamMapper = teamMapper;
        this.worker = worker;
        this.executor = executor;
        this.clockProvider = clockProvider;
        this.properties = properties;
        this.readDispatchGuard = readDispatchGuard;
    }

    /** Spring 注入：ReadDispatchGuard 由 monitor 模块提供，缺失时默认放行。 */
    @Autowired
    public DispatchScheduler(ExecutionTaskMapper taskMapper,
                             TeamMapper teamMapper,
                             ExecutionWorker worker,
                             @Qualifier("executionTaskExecutor") TaskExecutor executor,
                             ClockProvider clockProvider,
                             DwmProperties properties,
                             ObjectProvider<ReadDispatchGuard> guardProvider) {
        this(taskMapper, teamMapper, worker, executor, clockProvider, properties,
                guardProvider == null ? null : guardProvider.getIfAvailable());
    }

    @Scheduled(fixedDelay = 1000)
    public void scheduledDispatch() {
        try {
            dispatchOnce();
        } catch (Exception ex) {
            log.warn("Execution dispatch failed: {}", ex.getMessage());
        }
    }

    /** Public for deterministic tests and manual reconciliation. */
    public int dispatchOnce() {
        Instant now = clockProvider.now();
        List<ExecutionTask> ready = taskMapper.findReady(now);
        Map<Long, Deque<ExecutionTask>> byTeam = new LinkedHashMap<>();
        for (ExecutionTask task : ready) {
            byTeam.computeIfAbsent(task.getTeamId(), ignored -> new ArrayDeque<>()).addLast(task);
        }

        Set<Long> pausedTeams = new HashSet<>(teamMapper.findPausedTeamIds());
        Map<Long, Integer> runningByTeam = new HashMap<>();
        Map<Long, Integer> runningByRepository = new HashMap<>();
        Map<Long, Integer> runningByDag = new HashMap<>();
        int globalLimit = properties.getExecution().getMaxConcurrent();
        int globalRunning = taskMapper.countRunning();
        int dispatched = 0;
        boolean progressed = true;

        while (globalRunning < globalLimit && progressed) {
            progressed = false;
            for (Map.Entry<Long, Deque<ExecutionTask>> entry : byTeam.entrySet()) {
                if (globalRunning >= globalLimit) {
                    break;
                }
                Long teamId = entry.getKey();
                Deque<ExecutionTask> queue = entry.getValue();
                if (queue.isEmpty()) {
                    continue;
                }
                if (pausedTeams.contains(teamId)) {
                    markWait(queue.peekFirst(), "TEAM_PAUSED", now);
                    continue;
                }
                // 堆压力保护只拦 READ；被拦任务保留在队列中，后续可越过它派发 WRITE。
                ExecutionTask task = nextDispatchable(queue, now);
                if (task == null) {
                    continue;
                }
                String blocked = quotaBlocker(task, globalRunning, runningByTeam,
                        runningByRepository, runningByDag);
                if (blocked != null) {
                    markWait(task, blocked, now);
                    continue;
                }
                if (taskMapper.markRunning(task.getId(), now) != 1) {
                    queue.remove(task);
                    continue;
                }
                queue.remove(task);
                globalRunning++;
                runningByTeam.merge(teamId, 1, Integer::sum);
                if (task.getRepositoryId() != null) {
                    runningByRepository.merge(task.getRepositoryId(), 1, Integer::sum);
                }
                if (task.getDagRunId() != null) {
                    runningByDag.merge(task.getDagRunId(), 1, Integer::sum);
                }
                dispatched++;
                progressed = true;
                long taskId = task.getId();
                try {
                    executor.execute(() -> worker.run(taskId));
                } catch (RuntimeException ex) {
                    taskMapper.updateStatus(taskId, "QUEUED", "RUNNING");
                    globalRunning--;
                    dispatched--;
                    progressed = false;
                    log.warn("Execution task {} rejected by worker pool: {}", taskId, ex.getMessage());
                }
            }
        }

        markRemainingGlobalSlot(byTeam, pausedTeams, now);
        return dispatched;
    }

    private String quotaBlocker(ExecutionTask task,
                                int globalRunning,
                                Map<Long, Integer> runningByTeam,
                                Map<Long, Integer> runningByRepository,
                                Map<Long, Integer> runningByDag) {
        DwmProperties.ExecutionProperties limits = properties.getExecution();
        if (globalRunning >= limits.getMaxConcurrent()) {
            return "GLOBAL_SLOT";
        }
        if (runningByTeam.getOrDefault(task.getTeamId(), taskMapper.countRunningByTeam(task.getTeamId()))
                >= limits.getPerTeamLimit()) {
            return "TEAM_QUOTA";
        }
        if (task.getRepositoryId() != null
                && runningByRepository.getOrDefault(task.getRepositoryId(),
                taskMapper.countRunningByRepository(task.getRepositoryId())) >= limits.getPerRepositoryLimit()) {
            return "REPOSITORY_QUOTA";
        }
        if (task.getDagRunId() != null
                && runningByDag.getOrDefault(task.getDagRunId(),
                taskMapper.countRunningByDagRun(task.getDagRunId())) >= limits.getPerDagParallel()) {
            return "DAG_QUOTA";
        }
        return null;
    }

    private void markRemainingGlobalSlot(Map<Long, Deque<ExecutionTask>> byTeam,
                                         Set<Long> pausedTeams,
                                         Instant now) {
        for (Map.Entry<Long, Deque<ExecutionTask>> entry : byTeam.entrySet()) {
            if (pausedTeams.contains(entry.getKey())) {
                for (ExecutionTask task : entry.getValue()) {
                    markWait(task, "TEAM_PAUSED", now);
                }
                continue;
            }
            for (ExecutionTask task : entry.getValue()) {
                markWait(task, isReadBlocked(task) ? "HEAP_PRESSURE" : "GLOBAL_SLOT", now);
            }
        }
    }

    private ExecutionTask nextDispatchable(Deque<ExecutionTask> queue, Instant now) {
        for (ExecutionTask candidate : queue) {
            if (isReadBlocked(candidate)) {
                markWait(candidate, "HEAP_PRESSURE", now);
                continue;
            }
            return candidate;
        }
        return null;
    }

    private boolean isReadBlocked(ExecutionTask task) {
        return readDispatchGuard != null
                && "READ".equalsIgnoreCase(task.getTaskType())
                && !readDispatchGuard.allowReadDispatch(task);
    }

    private void markWait(ExecutionTask task, String reason, Instant now) {
        Instant since = task.getWaitSince() == null ? now : task.getWaitSince();
        taskMapper.updateWaitIfQueued(task.getId(), reason, since);
        task.setWaitSince(since);
    }
}
