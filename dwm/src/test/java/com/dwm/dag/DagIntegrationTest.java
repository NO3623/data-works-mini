package com.dwm.dag;

import com.dwm.auth.DwmPrincipal;
import com.dwm.connection.ClusterConnection;
import com.dwm.connection.ClusterConnectionMapper;
import com.dwm.connection.ConnectionCryptoService;
import com.dwm.execution.ExecutionTask;
import com.dwm.execution.ExecutionTaskMapper;
import com.dwm.project.Project;
import com.dwm.project.ProjectMapper;
import com.dwm.repository.HqlScript;
import com.dwm.repository.HqlScriptMapper;
import com.dwm.repository.HqlScriptVersion;
import com.dwm.repository.HqlScriptVersionMapper;
import com.dwm.repository.Repository;
import com.dwm.repository.RepositoryMapper;
import com.dwm.team.Team;
import com.dwm.team.TeamMapper;
import com.dwm.team.TeamMember;
import com.dwm.team.TeamMemberMapper;
import com.dwm.team.TeamRole;
import com.dwm.team.TeamRoleResolver;
import com.dwm.user.SysUser;
import com.dwm.user.SysUserMapper;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class DagIntegrationTest {

    @Autowired private MockMvc mockMvc;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private SysUserMapper userMapper;
    @Autowired private TeamMapper teamMapper;
    @Autowired private TeamMemberMapper memberMapper;
    @Autowired private TeamRoleResolver roleResolver;
    @Autowired private ProjectMapper projectMapper;
    @Autowired private RepositoryMapper repositoryMapper;
    @Autowired private ClusterConnectionMapper connectionMapper;
    @Autowired private HqlScriptMapper scriptMapper;
    @Autowired private HqlScriptVersionMapper versionMapper;
    @Autowired private ExecutionTaskMapper taskMapper;
    @Autowired private DagRunMapper runMapper;
    @Autowired private DagRunNodeMapper runNodeMapper;
    @Autowired private DagRunCoordinator coordinator;
    @Autowired private ConnectionCryptoService cryptoService;
    @Autowired private PasswordEncoder passwordEncoder;

    @Test
    void triggerDispatchesReadyNodesReusesExecutionChainAndAdvancesToSuccess() throws Exception {
        Fixture f = fixture("ok");
        CreatedDag dag = createDag(f, "dag-ok", null,
                List.of(node("n1", "SELECT * FROM " + f.db + ".t1"),
                        node("n2", "SELECT * FROM " + f.db + ".t2")),
                List.of(edge("n1", "n2")));
        assertThat(dag.failurePolicy).isEqualTo("STOP_ON_FAILURE");
        assertThat(dag.topoSeq("n1")).isEqualTo(1);
        assertThat(dag.topoSeq("n2")).isEqualTo(2);

        MvcResult triggerRes = mockMvc.perform(post("/teams/{teamId}/dags/{dagId}/runs",
                        f.team.getId(), dag.id)
                        .with(user(f.ownerPrincipal)).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.status").value("QUEUED"))
                .andExpect(jsonPath("$.data.failurePolicy").value("STOP_ON_FAILURE"))
                .andReturn();
        long runId = data(triggerRes).get("id").asLong();

        DagRun run = runMapper.findById(runId);
        assertThat(run.getStatus()).isEqualTo("RUNNING");
        assertThat(run.getStartedAt()).isNotNull();
        assertThat(run.getGraphSnapshot()).contains("\"nodes\"");
        assertThat(run.getDagVersion()).isEqualTo(1);

        DagRunNode n1 = nodeState(runId, dag.nodeId("n1"));
        DagRunNode n2 = nodeState(runId, dag.nodeId("n2"));
        assertThat(n1.getStatus()).isEqualTo("QUEUED");
        assertThat(n1.getTaskId()).isNotNull();
        assertThat(n2.getStatus()).isEqualTo("PENDING");
        assertThat(n2.getTaskId()).isNull();

        ExecutionTask task1 = taskMapper.findById(n1.getTaskId());
        assertThat(task1.getStatus()).isEqualTo("QUEUED");
        assertThat(task1.getDagRunId()).isEqualTo(runId);
        assertThat(task1.getDagNodeId()).isEqualTo(dag.nodeId("n1"));
        assertThat(task1.getSourceKey()).isEqualTo("dag:" + runId + ":" + dag.nodeId("n1"));
        assertThat(task1.getTaskType()).isEqualTo("READ");
        assertThat(task1.getLockKeys()).contains("table:" + f.connection.getClusterRef().toLowerCase() + ":"
                + f.db + ".t1");

        taskMapper.finish(task1.getId(), "SUCCESS", null, null, Instant.now());
        coordinator.advanceRun(runId);
        assertThat(nodeState(runId, dag.nodeId("n1")).getStatus()).isEqualTo("SUCCESS");
        DagRunNode n2After = nodeState(runId, dag.nodeId("n2"));
        assertThat(n2After.getStatus()).isEqualTo("QUEUED");
        assertThat(n2After.getTaskId()).isNotNull().isNotEqualTo(task1.getId());

        taskMapper.finish(n2After.getTaskId(), "SUCCESS", null, null, Instant.now());
        coordinator.advanceRun(runId);
        assertThat(nodeState(runId, dag.nodeId("n2")).getStatus()).isEqualTo("SUCCESS");
        DagRun finished = runMapper.findById(runId);
        assertThat(finished.getStatus()).isEqualTo("SUCCESS");
        assertThat(finished.getFinishedAt()).isNotNull();

        JsonNode graph = graph(f, runId);
        assertThat(graph.get("run").get("status").asText()).isEqualTo("SUCCESS");
        assertThat(graph.get("nodes")).hasSize(2);
        assertThat(graph.get("edges")).hasSize(1);
        assertThat(graph.get("layout")).isNotNull();
        assertThat(graphNode(graph, dag.nodeId("n1")).get("status").asText()).isEqualTo("SUCCESS");
        assertThat(graphNode(graph, dag.nodeId("n1")).get("attempt").asInt()).isZero();
        assertThat(graphNode(graph, dag.nodeId("n1")).get("taskId").asLong()).isEqualTo(task1.getId());
        assertThat(graphNode(graph, dag.nodeId("n2")).get("status").asText()).isEqualTo("SUCCESS");

        JsonNode timeline = json(mockMvc.perform(get("/teams/{teamId}/dag-runs/{runId}/timeline",
                        f.team.getId(), runId).with(user(f.ownerPrincipal)))
                .andExpect(status().isOk()).andReturn());
        assertThat(timeline.get("entries")).hasSize(2);
        assertThat(timeline.get("entries").get(0).get("name").asText()).isEqualTo("n1");

        // 详情与短路径同样可用
        mockMvc.perform(get("/dag-runs/{runId}", runId).with(user(f.ownerPrincipal)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.run.status").value("SUCCESS"))
                .andExpect(jsonPath("$.data.nodes.length()").value(2));
        mockMvc.perform(get("/dag-runs/{runId}/graph", runId).with(user(f.ownerPrincipal)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.run.status").value("SUCCESS"));
        mockMvc.perform(get("/teams/{teamId}/dag-runs", f.team.getId())
                        .param("dagId", String.valueOf(dag.id))
                        .param("status", "SUCCESS")
                        .with(user(f.ownerPrincipal)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(1));
    }

    @Test
    void duplicateTriggerIs409AndDisabledDagRejectsNewRunWhileSnapshotContinues() throws Exception {
        Fixture f = fixture("du");
        CreatedDag dag = createDag(f, "dag-dup", null,
                List.of(node("a", "SELECT * FROM " + f.db + ".t")), List.of());
        long runId = trigger(f, dag.id);

        mockMvc.perform(post("/teams/{teamId}/dags/{dagId}/runs", f.team.getId(), dag.id)
                        .with(user(f.ownerPrincipal)).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("DAG_RUN_ACTIVE"))
                .andExpect(jsonPath("$.data.existingRunId").value(runId));

        mockMvc.perform(patch("/teams/{teamId}/projects/{projectId}/repositories/{repositoryId}/dags/{dagId}",
                        f.team.getId(), f.project.getId(), f.repository.getId(), dag.id)
                        .with(user(f.ownerPrincipal)).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"enabled\":false}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.enabled").value(false));

        long taskId = nodeState(runId, dag.nodeId("a")).getTaskId();
        taskMapper.finish(taskId, "SUCCESS", null, null, Instant.now());
        coordinator.advanceRun(runId);
        assertThat(runMapper.findById(runId).getStatus()).isEqualTo("SUCCESS");

        mockMvc.perform(post("/teams/{teamId}/dags/{dagId}/runs", f.team.getId(), dag.id)
                        .with(user(f.ownerPrincipal)).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("DAG_DISABLED"));
    }

    @Test
    void stopOnFailureSkipsPendingCancelsQueuedAndLetsRunningNodesFinish() throws Exception {
        Fixture f = fixture("st");
        CreatedDag dag = createDag(f, "dag-stop", "STOP_ON_FAILURE",
                List.of(node("a", "SELECT * FROM " + f.db + ".ta"),
                        node("b", "SELECT * FROM " + f.db + ".tb"),
                        node("c", "SELECT * FROM " + f.db + ".tc")),
                List.of(edge("a", "b")));
        long run1 = trigger(f, dag.id);
        long taskA = nodeState(run1, dag.nodeId("a")).getTaskId();
        long taskC = nodeState(run1, dag.nodeId("c")).getTaskId();
        taskMapper.finish(taskA, "FAILED", "INTERNAL_ERROR", "boom", Instant.now());
        coordinator.advanceRun(run1);

        DagRunNode a1 = nodeState(run1, dag.nodeId("a"));
        DagRunNode b1 = nodeState(run1, dag.nodeId("b"));
        DagRunNode c1 = nodeState(run1, dag.nodeId("c"));
        assertThat(a1.getStatus()).isEqualTo("FAILED");
        assertThat(a1.getError()).contains("INTERNAL_ERROR");
        assertThat(b1.getStatus()).isEqualTo("SKIPPED");
        assertThat(b1.getSkipReason()).isEqualTo(DagRunPlanner.SKIP_DAG_STOPPED);
        assertThat(c1.getStatus()).isEqualTo("CANCELLED");
        assertThat(taskMapper.findById(taskC).getStatus()).isEqualTo("CANCELLED");
        assertThat(runMapper.findById(run1).getStatus()).isEqualTo("FAILED");

        // 已在运行的节点跑完：运行先保持 RUNNING，结束后聚合为 FAILED
        long run2 = trigger(f, dag.id);
        long taskA2 = nodeState(run2, dag.nodeId("a")).getTaskId();
        long taskC2 = nodeState(run2, dag.nodeId("c")).getTaskId();
        taskMapper.markRunning(taskA2, Instant.now());
        taskMapper.markRunning(taskC2, Instant.now());
        coordinator.advanceRun(run2);
        taskMapper.finish(taskA2, "FAILED", "INTERNAL_ERROR", "boom", Instant.now());
        coordinator.advanceRun(run2);
        assertThat(nodeState(run2, dag.nodeId("a")).getStatus()).isEqualTo("FAILED");
        assertThat(nodeState(run2, dag.nodeId("b")).getStatus()).isEqualTo("SKIPPED");
        assertThat(nodeState(run2, dag.nodeId("c")).getStatus()).isEqualTo("RUNNING");
        assertThat(taskMapper.findById(taskC2).getStatus()).isEqualTo("RUNNING");
        assertThat(runMapper.findById(run2).getStatus()).isEqualTo("RUNNING");

        taskMapper.finish(taskC2, "SUCCESS", null, null, Instant.now());
        coordinator.advanceRun(run2);
        assertThat(nodeState(run2, dag.nodeId("c")).getStatus()).isEqualTo("SUCCESS");
        assertThat(runMapper.findById(run2).getStatus()).isEqualTo("FAILED");
    }

    @Test
    void continueOnFailureSkipsDownstreamOnlyAndOtherBranchesProducePartialSuccess() throws Exception {
        Fixture f = fixture("ct");
        CreatedDag dag = createDag(f, "dag-continue", "CONTINUE_ON_FAILURE",
                List.of(node("a", "SELECT * FROM " + f.db + ".ta"),
                        node("b", "SELECT * FROM " + f.db + ".tb"),
                        node("c", "SELECT * FROM " + f.db + ".tc")),
                List.of(edge("a", "b")));
        long runId = trigger(f, dag.id);
        long taskA = nodeState(runId, dag.nodeId("a")).getTaskId();
        long taskC = nodeState(runId, dag.nodeId("c")).getTaskId();
        taskMapper.finish(taskA, "FAILED", "INTERNAL_ERROR", "boom", Instant.now());
        coordinator.advanceRun(runId);

        assertThat(nodeState(runId, dag.nodeId("a")).getStatus()).isEqualTo("FAILED");
        DagRunNode b = nodeState(runId, dag.nodeId("b"));
        assertThat(b.getStatus()).isEqualTo("SKIPPED");
        assertThat(b.getSkipReason()).isEqualTo(DagRunPlanner.SKIP_UPSTREAM_FAILED);
        DagRunNode c = nodeState(runId, dag.nodeId("c"));
        assertThat(c.getStatus()).isEqualTo("QUEUED");
        assertThat(taskMapper.findById(taskC).getStatus()).isEqualTo("QUEUED");
        assertThat(runMapper.findById(runId).getStatus()).isEqualTo("RUNNING");

        taskMapper.finish(taskC, "SUCCESS", null, null, Instant.now());
        coordinator.advanceRun(runId);
        assertThat(nodeState(runId, dag.nodeId("c")).getStatus()).isEqualTo("SUCCESS");
        assertThat(runMapper.findById(runId).getStatus()).isEqualTo("PARTIAL_SUCCESS");
    }

    @Test
    void pauseOnFailureBlocksDownstreamThenRetryAndSkipRecover() throws Exception {
        Fixture f = fixture("pz");
        CreatedDag dag = createDag(f, "dag-pause", "PAUSE_ON_FAILURE",
                List.of(node("a", "SELECT * FROM " + f.db + ".ta"),
                        node("b", "SELECT * FROM " + f.db + ".tb"),
                        node("c", "SELECT * FROM " + f.db + ".tc")),
                List.of(edge("a", "b")));
        long runId = trigger(f, dag.id);
        long taskA = nodeState(runId, dag.nodeId("a")).getTaskId();
        long taskC = nodeState(runId, dag.nodeId("c")).getTaskId();
        taskMapper.finish(taskA, "FAILED", "INTERNAL_ERROR", "boom", Instant.now());
        taskMapper.finish(taskC, "SUCCESS", null, null, Instant.now());
        coordinator.advanceRun(runId);

        assertThat(nodeState(runId, dag.nodeId("a")).getStatus()).isEqualTo("FAILED");
        assertThat(nodeState(runId, dag.nodeId("b")).getStatus()).isEqualTo("BLOCKED");
        assertThat(nodeState(runId, dag.nodeId("c")).getStatus()).isEqualTo("SUCCESS");
        assertThat(runMapper.findById(runId).getStatus()).isEqualTo("PAUSED");

        // 对失败节点 retry：attempt 递增并重新派发；下游 BLOCKED 复位 PENDING
        mockMvc.perform(post("/teams/{teamId}/dag-runs/{runId}/nodes/{nodeId}/retry",
                        f.team.getId(), runId, dag.nodeId("a"))
                        .with(user(f.ownerPrincipal)).with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("RUNNING"));
        DagRunNode aRetried = nodeState(runId, dag.nodeId("a"));
        assertThat(aRetried.getStatus()).isEqualTo("QUEUED");
        assertThat(aRetried.getAttempt()).isEqualTo(1);
        assertThat(aRetried.getTaskId()).isNotNull().isNotEqualTo(taskA);
        assertThat(nodeState(runId, dag.nodeId("b")).getStatus()).isEqualTo("PENDING");

        ExecutionTask retryTask = taskMapper.findById(aRetried.getTaskId());
        assertThat(retryTask.getAttempt()).isEqualTo(1);
        taskMapper.finish(retryTask.getId(), "SUCCESS", null, null, Instant.now());
        coordinator.advanceRun(runId);
        assertThat(nodeState(runId, dag.nodeId("a")).getStatus()).isEqualTo("SUCCESS");
        DagRunNode b = nodeState(runId, dag.nodeId("b"));
        assertThat(b.getStatus()).isEqualTo("QUEUED");
        assertThat(b.getTaskId()).isNotNull();
        taskMapper.finish(b.getTaskId(), "SUCCESS", null, null, Instant.now());
        coordinator.advanceRun(runId);
        assertThat(nodeState(runId, dag.nodeId("b")).getStatus()).isEqualTo("SUCCESS");
        assertThat(runMapper.findById(runId).getStatus()).isEqualTo("SUCCESS");

        // skip 恢复：失败节点及下游 SKIPPED，运行聚合为 SUCCESS
        long run2 = trigger(f, dag.id);
        long taskA2 = nodeState(run2, dag.nodeId("a")).getTaskId();
        long taskC2 = nodeState(run2, dag.nodeId("c")).getTaskId();
        taskMapper.finish(taskA2, "FAILED", "INTERNAL_ERROR", "boom", Instant.now());
        taskMapper.finish(taskC2, "SUCCESS", null, null, Instant.now());
        coordinator.advanceRun(run2);
        assertThat(runMapper.findById(run2).getStatus()).isEqualTo("PAUSED");

        mockMvc.perform(post("/teams/{teamId}/dag-runs/{runId}/nodes/{nodeId}/skip",
                        f.team.getId(), run2, dag.nodeId("a"))
                        .with(user(f.ownerPrincipal)).with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("SUCCESS"));
        DagRunNode skippedA = nodeState(run2, dag.nodeId("a"));
        DagRunNode skippedB = nodeState(run2, dag.nodeId("b"));
        assertThat(skippedA.getStatus()).isEqualTo("SKIPPED");
        assertThat(skippedA.getSkipReason()).isEqualTo(DagRunPlanner.SKIP_USER);
        assertThat(skippedB.getStatus()).isEqualTo("SKIPPED");
        assertThat(skippedB.getSkipReason()).isEqualTo(DagRunPlanner.SKIP_UPSTREAM_SKIPPED);
        assertThat(runMapper.findById(run2).getStatus()).isEqualTo("SUCCESS");
    }

    @Test
    void cancelRunAndSingleNodeCancelFollowStateMachine() throws Exception {
        Fixture f = fixture("cn");
        CreatedDag dag = createDag(f, "dag-cancel", null,
                List.of(node("a", "INSERT INTO " + f.db + ".ta VALUES (1)"),
                        node("b", "SELECT * FROM " + f.db + ".tb"),
                        node("c", "SELECT * FROM " + f.db + ".tc")),
                List.of(edge("a", "b")));
        long run1 = trigger(f, dag.id);
        long taskA = nodeState(run1, dag.nodeId("a")).getTaskId();
        long taskC = nodeState(run1, dag.nodeId("c")).getTaskId();
        assertThat(taskMapper.findById(taskA).getTaskType()).isEqualTo("WRITE");
        taskMapper.markRunning(taskA, Instant.now());
        coordinator.advanceRun(run1);
        assertThat(nodeState(run1, dag.nodeId("a")).getStatus()).isEqualTo("RUNNING");

        mockMvc.perform(post("/teams/{teamId}/dag-runs/{runId}/cancel", f.team.getId(), run1)
                        .with(user(f.ownerPrincipal)).with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("CANCELLED"));
        assertThat(nodeState(run1, dag.nodeId("a")).getStatus()).isEqualTo("CANCELLED");
        assertThat(nodeState(run1, dag.nodeId("b")).getStatus()).isEqualTo("SKIPPED");
        assertThat(nodeState(run1, dag.nodeId("b")).getSkipReason()).isEqualTo(DagRunPlanner.SKIP_RUN_CANCELLED);
        assertThat(nodeState(run1, dag.nodeId("c")).getStatus()).isEqualTo("CANCELLED");
        ExecutionTask cancelledA = taskMapper.findById(taskA);
        assertThat(cancelledA.getStatus()).isEqualTo("CANCELLED");
        assertThat(cancelledA.getErrorMessage()).contains("写入可能不完整，请校验目标表");
        assertThat(taskMapper.findById(taskC).getStatus()).isEqualTo("CANCELLED");
        assertThat(runMapper.findById(run1).getStatus()).isEqualTo("CANCELLED");

        // 单节点取消：下游 SKIPPED，同级继续；完成后聚合为 CANCELLED
        long run2 = trigger(f, dag.id);
        long c2Task = nodeState(run2, dag.nodeId("c")).getTaskId();
        mockMvc.perform(post("/teams/{teamId}/dag-runs/{runId}/nodes/{nodeId}/cancel",
                        f.team.getId(), run2, 999999L)
                        .with(user(f.ownerPrincipal)).with(csrf()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("NOT_DAG_NODE"));
        mockMvc.perform(post("/teams/{teamId}/dag-runs/{runId}/nodes/{nodeId}/cancel",
                        f.team.getId(), run2, dag.nodeId("a"))
                        .with(user(f.ownerPrincipal)).with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("RUNNING"));
        assertThat(nodeState(run2, dag.nodeId("a")).getStatus()).isEqualTo("CANCELLED");
        assertThat(nodeState(run2, dag.nodeId("b")).getStatus()).isEqualTo("SKIPPED");
        assertThat(nodeState(run2, dag.nodeId("b")).getSkipReason())
                .isEqualTo(DagRunPlanner.SKIP_UPSTREAM_CANCELLED);
        assertThat(nodeState(run2, dag.nodeId("c")).getStatus()).isEqualTo("QUEUED");
        assertThat(taskMapper.findById(c2Task).getStatus()).isEqualTo("QUEUED");

        taskMapper.finish(c2Task, "SUCCESS", null, null, Instant.now());
        coordinator.advanceRun(run2);
        assertThat(nodeState(run2, dag.nodeId("c")).getStatus()).isEqualTo("SUCCESS");
        assertThat(runMapper.findById(run2).getStatus()).isEqualTo("CANCELLED");
    }

    @Test
    void rerunModesScopeErrorsAndActiveConflicts() throws Exception {
        Fixture f = fixture("rr");
        CreatedDag dag = createDag(f, "dag-rerun", "CONTINUE_ON_FAILURE",
                List.of(node("a", "SELECT * FROM " + f.db + ".ta"),
                        node("b", "SELECT * FROM " + f.db + ".tb"),
                        node("c", "SELECT * FROM " + f.db + ".tc")),
                List.of(edge("a", "b")));
        long run1 = trigger(f, dag.id);
        long taskA = nodeState(run1, dag.nodeId("a")).getTaskId();
        long taskC = nodeState(run1, dag.nodeId("c")).getTaskId();
        taskMapper.finish(taskA, "FAILED", "INTERNAL_ERROR", "boom", Instant.now());
        taskMapper.finish(taskC, "SUCCESS", null, null, Instant.now());
        coordinator.advanceRun(run1);
        assertThat(runMapper.findById(run1).getStatus()).isEqualTo("PARTIAL_SUCCESS");

        // FAILED_AND_DOWNSTREAM（默认）
        MvcResult defaultRerun = mockMvc.perform(post("/teams/{teamId}/dag-runs/{runId}/rerun",
                        f.team.getId(), run1)
                        .with(user(f.ownerPrincipal)).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.rerunOf").value(run1))
                .andExpect(jsonPath("$.data.rerunMode").value("FAILED_AND_DOWNSTREAM"))
                .andReturn();
        long run2 = data(defaultRerun).get("id").asLong();
        assertThat(runMapper.findById(run1).getStatus()).isEqualTo("PARTIAL_SUCCESS");
        assertThat(nodeState(run1, dag.nodeId("b")).getStatus()).isEqualTo("SKIPPED");

        DagRunNode c2 = nodeState(run2, dag.nodeId("c"));
        assertThat(c2.getStatus()).isEqualTo("SKIPPED");
        assertThat(c2.getSkipReason()).isEqualTo(DagRunPlanner.SKIP_NOT_IN_RERUN_SCOPE);
        DagRunNode a2 = nodeState(run2, dag.nodeId("a"));
        assertThat(a2.getStatus()).isEqualTo("QUEUED");
        assertThat(a2.getTaskId()).isNotNull().isNotEqualTo(taskA);
        assertThat(nodeState(run2, dag.nodeId("b")).getStatus()).isEqualTo("PENDING");
        assertThat(runMapper.findById(run2).getStatus()).isEqualTo("RUNNING");

        // 活跃运行的 rerun 与同 DAG 另一活跃运行都返回 409 带 existingRunId
        mockMvc.perform(post("/teams/{teamId}/dag-runs/{runId}/rerun", f.team.getId(), run2)
                        .with(user(f.ownerPrincipal)).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("DAG_RUN_ACTIVE"))
                .andExpect(jsonPath("$.data.existingRunId").value(run2));
        mockMvc.perform(post("/teams/{teamId}/dag-runs/{runId}/rerun", f.team.getId(), run1)
                        .with(user(f.ownerPrincipal)).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("DAG_RUN_ACTIVE"))
                .andExpect(jsonPath("$.data.existingRunId").value(run2));

        // 完成 run2 为 SUCCESS
        long a2Task = a2.getTaskId();
        taskMapper.finish(a2Task, "SUCCESS", null, null, Instant.now());
        coordinator.advanceRun(run2);
        DagRunNode b2 = nodeState(run2, dag.nodeId("b"));
        assertThat(b2.getStatus()).isEqualTo("QUEUED");
        taskMapper.finish(b2.getTaskId(), "SUCCESS", null, null, Instant.now());
        coordinator.advanceRun(run2);
        assertThat(runMapper.findById(run2).getStatus()).isEqualTo("SUCCESS");

        // SUCCESS 运行只允许 FULL
        mockMvc.perform(post("/teams/{teamId}/dag-runs/{runId}/rerun", f.team.getId(), run2)
                        .with(user(f.ownerPrincipal)).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("RERUN_MODE_NOT_ALLOWED"));
        MvcResult fullRerun = mockMvc.perform(post("/teams/{teamId}/dag-runs/{runId}/rerun",
                        f.team.getId(), run2)
                        .with(user(f.ownerPrincipal)).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"mode\":\"FULL\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.rerunMode").value("FULL"))
                .andReturn();
        long run3 = data(fullRerun).get("id").asLong();
        assertThat(nodeState(run3, dag.nodeId("a")).getStatus()).isEqualTo("QUEUED");
        assertThat(nodeState(run3, dag.nodeId("c")).getStatus()).isEqualTo("QUEUED");
        assertThat(nodeState(run3, dag.nodeId("b")).getStatus()).isEqualTo("PENDING");
        mockMvc.perform(post("/teams/{teamId}/dag-runs/{runId}/cancel", f.team.getId(), run3)
                        .with(user(f.ownerPrincipal)).with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("CANCELLED"));

        // MANUAL：nodeIds 必须属于该 DAG；范围外节点 SKIPPED NOT_IN_RERUN_SCOPE
        mockMvc.perform(post("/teams/{teamId}/dag-runs/{runId}/rerun", f.team.getId(), run1)
                        .with(user(f.ownerPrincipal)).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"mode\":\"MANUAL\",\"nodeIds\":[999999]}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("NOT_DAG_NODE"));
        mockMvc.perform(post("/teams/{teamId}/dag-runs/{runId}/rerun", f.team.getId(), run1)
                        .with(user(f.ownerPrincipal)).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"mode\":\"MANUAL\",\"nodeIds\":[" + dag.nodeId("c") + "]}"))
                .andExpect(status().isCreated());
        long run4 = runMapper.findByTeam(f.team.getId()).get(0).getId();
        DagRunNode a4 = nodeState(run4, dag.nodeId("a"));
        DagRunNode b4 = nodeState(run4, dag.nodeId("b"));
        DagRunNode c4 = nodeState(run4, dag.nodeId("c"));
        assertThat(a4.getStatus()).isEqualTo("SKIPPED");
        assertThat(a4.getSkipReason()).isEqualTo(DagRunPlanner.SKIP_NOT_IN_RERUN_SCOPE);
        assertThat(b4.getStatus()).isEqualTo("SKIPPED");
        assertThat(b4.getSkipReason()).isEqualTo(DagRunPlanner.SKIP_NOT_IN_RERUN_SCOPE);
        assertThat(c4.getStatus()).isEqualTo("QUEUED");
        taskMapper.finish(c4.getTaskId(), "SUCCESS", null, null, Instant.now());
        coordinator.advanceRun(run4);
        assertThat(runMapper.findById(run4).getStatus()).isEqualTo("SUCCESS");
    }

    @Test
    void restartReconciliationInterruptsRunningNodesAndKeepsPausedRunsPaused() throws Exception {
        Fixture f = fixture("rc");
        CreatedDag dag = createDag(f, "dag-reconcile", "STOP_ON_FAILURE",
                List.of(node("a", "SELECT * FROM " + f.db + ".ta"),
                        node("b", "SELECT * FROM " + f.db + ".tb"),
                        node("c", "SELECT * FROM " + f.db + ".tc")),
                List.of(edge("a", "b")));
        long runId = trigger(f, dag.id);
        long taskA = nodeState(runId, dag.nodeId("a")).getTaskId();
        long taskC = nodeState(runId, dag.nodeId("c")).getTaskId();
        taskMapper.markRunning(taskA, Instant.now());
        taskMapper.markRunning(taskC, Instant.now());
        coordinator.advanceRun(runId);
        assertThat(nodeState(runId, dag.nodeId("a")).getStatus()).isEqualTo("RUNNING");
        assertThat(nodeState(runId, dag.nodeId("c")).getStatus()).isEqualTo("RUNNING");

        coordinator.reconcileOnStartup();

        assertThat(taskMapper.findById(taskA).getStatus()).isEqualTo("INTERRUPTED");
        assertThat(taskMapper.findById(taskC).getStatus()).isEqualTo("INTERRUPTED");
        DagRunNode a = nodeState(runId, dag.nodeId("a"));
        assertThat(a.getStatus()).isEqualTo("INTERRUPTED");
        assertThat(a.getAttempt()).isZero();
        assertThat(a.getTaskId()).isEqualTo(taskA);
        assertThat(nodeState(runId, dag.nodeId("c")).getStatus()).isEqualTo("INTERRUPTED");
        DagRunNode b = nodeState(runId, dag.nodeId("b"));
        assertThat(b.getStatus()).isEqualTo("SKIPPED");
        assertThat(b.getSkipReason()).isEqualTo(DagRunPlanner.SKIP_UPSTREAM_INTERRUPTED);
        DagRun interruptedRun = runMapper.findById(runId);
        assertThat(interruptedRun.getStatus()).isEqualTo("INTERRUPTED");
        assertThat(interruptedRun.getFinishedAt()).isNotNull();
        // 不自动续跑：节点仍保留中断时的 taskId，没有新建任务
        assertThat(runNodeMapper.findByRunId(runId)).hasSize(3);

        // PAUSED 运行保持 PAUSED
        CreatedDag pauseDag = createDag(f, "dag-reconcile-pause", "PAUSE_ON_FAILURE",
                List.of(node("x", "SELECT * FROM " + f.db + ".tx"),
                        node("y", "SELECT * FROM " + f.db + ".ty")),
                List.of());
        long pausedRun = trigger(f, pauseDag.id);
        long xTask = nodeState(pausedRun, pauseDag.nodeId("x")).getTaskId();
        long yTask = nodeState(pausedRun, pauseDag.nodeId("y")).getTaskId();
        taskMapper.finish(xTask, "FAILED", "INTERNAL_ERROR", "boom", Instant.now());
        taskMapper.finish(yTask, "SUCCESS", null, null, Instant.now());
        coordinator.advanceRun(pausedRun);
        assertThat(runMapper.findById(pausedRun).getStatus()).isEqualTo("PAUSED");
        coordinator.reconcileOnStartup();
        assertThat(runMapper.findById(pausedRun).getStatus()).isEqualTo("PAUSED");
    }

    @Test
    void definitionValidationRejectsCycleDuplicateEdgeAndCrossTeamReferences() throws Exception {
        Fixture f = fixture("vd");
        Fixture other = fixture("vo");

        // 环检测返回环路径
        mockMvc.perform(post("/teams/{teamId}/projects/{projectId}/repositories/{repositoryId}/dags",
                        f.team.getId(), f.project.getId(), f.repository.getId())
                        .with(user(f.ownerPrincipal)).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "name", "cycle-dag",
                                "nodes", List.of(node("a", "SELECT 1"), node("b", "SELECT 2")),
                                "edges", List.of(edge("a", "b"), edge("b", "a"))))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("BAD_REQUEST"))
                .andExpect(jsonPath("$.message").value("DAG 存在环: a -> b -> a"))
                .andExpect(jsonPath("$.data.cyclePath.length()").value(3))
                .andExpect(jsonPath("$.data.cyclePath[0]").value("a"))
                .andExpect(jsonPath("$.data.cyclePath[2]").value("a"));

        mockMvc.perform(post("/teams/{teamId}/projects/{projectId}/repositories/{repositoryId}/dags",
                        f.team.getId(), f.project.getId(), f.repository.getId())
                        .with(user(f.ownerPrincipal)).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "name", "dup-edge-dag",
                                "nodes", List.of(node("a", "SELECT 1"), node("b", "SELECT 2")),
                                "edges", List.of(edge("a", "b"), edge("a", "b"))))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("BAD_REQUEST"));

        // 节点引用其他团队的连接
        Map<String, Object> crossConnectionNode = node("a", "SELECT 1");
        crossConnectionNode.put("connectionId", other.connection.getId());
        mockMvc.perform(post("/teams/{teamId}/projects/{projectId}/repositories/{repositoryId}/dags",
                        f.team.getId(), f.project.getId(), f.repository.getId())
                        .with(user(f.ownerPrincipal)).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "name", "cross-conn-dag",
                                "nodes", List.of(crossConnectionNode)))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("BAD_REQUEST"))
                .andExpect(jsonPath("$.message").value("节点引用的连接不属于当前团队"));

        // 节点引用其他团队的脚本
        HqlScript otherScript = script(other.repository, "other.sql", "SELECT 1", other.db);
        Map<String, Object> crossScriptNode = new LinkedHashMap<>();
        crossScriptNode.put("name", "a");
        crossScriptNode.put("scriptId", otherScript.getId());
        mockMvc.perform(post("/teams/{teamId}/projects/{projectId}/repositories/{repositoryId}/dags",
                        f.team.getId(), f.project.getId(), f.repository.getId())
                        .with(user(f.ownerPrincipal)).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "name", "cross-script-dag",
                                "nodes", List.of(crossScriptNode)))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("BAD_REQUEST"))
                .andExpect(jsonPath("$.message").value("节点引用的脚本不属于当前团队"));
    }

    @Test
    void scriptNodeResolvesScriptVersionAndConnectionForExecutionTask() throws Exception {
        Fixture f = fixture("sc");
        HqlScript script = script(f.repository, "node.sql", "SELECT * FROM ${db}.tbl", f.db);
        Map<String, Object> scriptNode = new LinkedHashMap<>();
        scriptNode.put("name", "s1");
        scriptNode.put("scriptId", script.getId());
        scriptNode.put("params", Map.of("db", f.db));
        CreatedDag dag = createDag(f, "dag-script", null, List.of(scriptNode), List.of());
        long runId = trigger(f, dag.id);
        long taskId = nodeState(runId, dag.nodeId("s1")).getTaskId();
        ExecutionTask task = taskMapper.findById(taskId);
        assertThat(task.getSqlText()).isEqualTo("SELECT * FROM " + f.db + ".tbl");
        assertThat(task.getConnectionId()).isEqualTo(f.connection.getId());
        assertThat(task.getSubmitterId()).isEqualTo(f.owner.getId());
        assertThat(task.getTaskType()).isEqualTo("READ");
    }

    @Test
    void permissionsNonMember404ViewerReadOnlyAndWrite403() throws Exception {
        Fixture f = fixture("pm");
        CreatedDag dag = createDag(f, "dag-perm", null,
                List.of(node("a", "SELECT * FROM " + f.db + ".t")), List.of());
        long runId = trigger(f, dag.id);

        SysUser outsider = createUser("pm-outsider-" + suffix(), "USER");
        DwmPrincipal outsiderPrincipal = principal(outsider);
        SysUser viewer = createUser("pm-viewer-" + suffix(), "USER");
        member(f.team, viewer, TeamRole.VIEWER);
        DwmPrincipal viewerPrincipal = principal(viewer);

        mockMvc.perform(get("/teams/{teamId}/dag-runs", f.team.getId()).with(user(outsiderPrincipal)))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("TEAM_RESOURCE_NOT_FOUND"));
        mockMvc.perform(get("/dag-runs/{runId}/graph", runId).with(user(outsiderPrincipal)))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("TEAM_RESOURCE_NOT_FOUND"));
        mockMvc.perform(post("/teams/{teamId}/dags/{dagId}/runs", f.team.getId(), dag.id)
                        .with(user(outsiderPrincipal)).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("TEAM_RESOURCE_NOT_FOUND"));

        mockMvc.perform(get("/teams/{teamId}/dag-runs/{runId}/graph", f.team.getId(), runId)
                        .with(user(viewerPrincipal)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.run.id").value(runId));
        mockMvc.perform(post("/teams/{teamId}/dags/{dagId}/runs", f.team.getId(), dag.id)
                        .with(user(viewerPrincipal)).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("TEAM_ROLE_INSUFFICIENT"));
        mockMvc.perform(post("/teams/{teamId}/projects/{projectId}/repositories/{repositoryId}/dags",
                        f.team.getId(), f.project.getId(), f.repository.getId())
                        .with(user(viewerPrincipal)).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "name", "viewer-dag",
                                "nodes", List.of(node("a", "SELECT 1"))))))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("TEAM_ROLE_INSUFFICIENT"));
        mockMvc.perform(post("/teams/{teamId}/dag-runs/{runId}/cancel", f.team.getId(), runId)
                        .with(user(viewerPrincipal)).with(csrf()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("TEAM_ROLE_INSUFFICIENT"));
    }

    private long trigger(Fixture f, long dagId) throws Exception {
        MvcResult result = mockMvc.perform(post("/teams/{teamId}/dags/{dagId}/runs", f.team.getId(), dagId)
                        .with(user(f.ownerPrincipal)).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isCreated())
                .andReturn();
        return data(result).get("id").asLong();
    }

    private JsonNode graph(Fixture f, long runId) throws Exception {
        MvcResult result = mockMvc.perform(get("/teams/{teamId}/dag-runs/{runId}/graph", f.team.getId(), runId)
                        .with(user(f.ownerPrincipal)))
                .andExpect(status().isOk())
                .andReturn();
        return data(result);
    }

    private static JsonNode graphNode(JsonNode graph, long nodeId) {
        for (JsonNode node : graph.get("nodes")) {
            if (node.get("nodeId").asLong() == nodeId) {
                return node;
            }
        }
        throw new IllegalStateException("node not found in graph: " + nodeId);
    }

    private DagRunNode nodeState(long runId, long nodeId) {
        return runNodeMapper.findByRunId(runId).stream()
                .filter(node -> node.getNodeId().equals(nodeId))
                .findFirst()
                .orElseThrow();
    }

    private CreatedDag createDag(Fixture f, String name, String policy,
                                 List<Map<String, Object>> nodes, List<Map<String, Object>> edges) throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("name", name);
        if (policy != null) {
            body.put("failurePolicy", policy);
        }
        body.put("nodes", nodes);
        body.put("edges", edges);
        MvcResult result = mockMvc.perform(
                        post("/teams/{teamId}/projects/{projectId}/repositories/{repositoryId}/dags",
                                f.team.getId(), f.project.getId(), f.repository.getId())
                                .with(user(f.ownerPrincipal)).with(csrf())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(body)))
                .andExpect(status().isCreated())
                .andReturn();
        JsonNode dag = data(result);
        Map<String, Long> nodeIds = new LinkedHashMap<>();
        Map<String, Integer> topoSeqs = new LinkedHashMap<>();
        for (JsonNode node : dag.get("nodes")) {
            nodeIds.put(node.get("name").asText(), node.get("id").asLong());
            topoSeqs.put(node.get("name").asText(), node.get("topoSeq").asInt());
        }
        return new CreatedDag(dag.get("id").asLong(), dag.get("failurePolicy").asText(), nodeIds, topoSeqs);
    }

    private static Map<String, Object> node(String name, String sqlText) {
        Map<String, Object> node = new LinkedHashMap<>();
        node.put("name", name);
        node.put("sqlText", sqlText);
        return node;
    }

    private static Map<String, Object> edge(String from, String to) {
        Map<String, Object> edge = new LinkedHashMap<>();
        edge.put("from", from);
        edge.put("to", to);
        return edge;
    }

    private static JsonNode data(MvcResult result) throws Exception {
        return new ObjectMapper().readTree(result.getResponse().getContentAsString()).get("data");
    }

    private static JsonNode json(MvcResult result) throws Exception {
        return new ObjectMapper().readTree(result.getResponse().getContentAsString()).get("data");
    }

    private Fixture fixture(String prefix) {
        String suffix = suffix();
        SysUser owner = createUser(prefix + "-owner-" + suffix, "USER");
        Team team = new Team();
        team.setCode("t" + suffix);
        team.setName("t" + suffix);
        team.setCreatedBy(owner.getId());
        teamMapper.insert(team);
        member(team, owner, TeamRole.OWNER);
        Project project = new Project();
        project.setTeamId(team.getId());
        project.setCode("p" + suffix);
        project.setName("p" + suffix);
        project.setOwnerId(owner.getId());
        projectMapper.insert(project);
        ClusterConnection connection = new ClusterConnection();
        connection.setTeamId(team.getId());
        connection.setName("c" + suffix);
        connection.setJdbcUrl("jdbc:hive2://127.0.0.1:10000/default");
        connection.setClusterRef("cluster-" + suffix);
        connection.setUsername("hive");
        connection.setPasswordEnc(cryptoService.encrypt(team.getId(), 1, "secret"));
        connection.setKeyVersion(1);
        connection.setCreatedBy(owner.getId());
        connection.setUpdatedBy(owner.getId());
        connectionMapper.insert(connection);
        Repository repository = new Repository();
        repository.setProjectId(project.getId());
        repository.setName("r" + suffix);
        repository.setDefaultConnectionId(connection.getId());
        repository.setLayout("{\"zoom\":1}");
        repositoryMapper.insert(repository);
        return new Fixture(owner, principal(owner), team, project, repository, connection, team.getCode() + "_dw");
    }

    private HqlScript script(Repository repository, String name, String content, String defaultDb) {
        HqlScript script = new HqlScript();
        script.setRepositoryId(repository.getId());
        script.setName(name);
        script.setDefaultDb(defaultDb);
        script.setCurrentVersion(1);
        script.setEnabled(true);
        script.setTimeoutSec(600);
        scriptMapper.insert(script);
        HqlScriptVersion version = new HqlScriptVersion();
        version.setScriptId(script.getId());
        version.setVersionNo(1);
        version.setContent(content);
        versionMapper.insert(version);
        return script;
    }

    private SysUser createUser(String username, String globalRole) {
        SysUser user = new SysUser();
        user.setUsername(username);
        user.setPasswordHash(passwordEncoder.encode("Pass@123"));
        user.setDisplayName(username);
        user.setEnabled(true);
        user.setGlobalRole(globalRole);
        user.setAuthSource("LOCAL");
        userMapper.insert(user);
        return user;
    }

    private void member(Team team, SysUser user, TeamRole role) {
        TeamMember member = new TeamMember();
        member.setTeamId(team.getId());
        member.setUserId(user.getId());
        member.setTeamRole(role.name());
        memberMapper.insert(member);
        roleResolver.evict(user.getId());
    }

    private static DwmPrincipal principal(SysUser user) {
        return new DwmPrincipal(user.getId(), user.getUsername(), user.getGlobalRole(), user.getAuthSource());
    }

    private static String suffix() {
        return UUID.randomUUID().toString().replace("-", "").substring(0, 8);
    }

    private record Fixture(SysUser owner, DwmPrincipal ownerPrincipal, Team team, Project project,
                           Repository repository, ClusterConnection connection, String db) {
    }

    private record CreatedDag(long id, String failurePolicy, Map<String, Long> nodeIds,
                              Map<String, Integer> topoSeqs) {
        long nodeId(String name) {
            Long id = nodeIds.get(name);
            if (id == null) {
                throw new IllegalStateException("unknown node " + name);
            }
            return id;
        }

        int topoSeq(String name) {
            return topoSeqs.get(name);
        }
    }
}
