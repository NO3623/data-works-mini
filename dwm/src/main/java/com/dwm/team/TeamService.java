package com.dwm.team;

import com.dwm.auth.DwmPrincipal;
import com.dwm.common.DwmException;
import com.dwm.common.ErrorCode;
import com.dwm.security.AuditService;
import com.dwm.security.TeamAccessGuard;
import com.dwm.user.SysUser;
import com.dwm.user.SysUserMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;

@Service
@Transactional(readOnly = true)
public class TeamService {

    private final TeamMapper teamMapper;
    private final TeamMemberMapper memberMapper;
    private final SysUserMapper userMapper;
    private final TeamAccessGuard accessGuard;
    private final TeamRoleResolver roleResolver;
    private final AuditService auditService;

    public TeamService(TeamMapper teamMapper,
                       TeamMemberMapper memberMapper,
                       SysUserMapper userMapper,
                       TeamAccessGuard accessGuard,
                       TeamRoleResolver roleResolver,
                       AuditService auditService) {
        this.teamMapper = teamMapper;
        this.memberMapper = memberMapper;
        this.userMapper = userMapper;
        this.accessGuard = accessGuard;
        this.roleResolver = roleResolver;
        this.auditService = auditService;
    }

    @Transactional
    public Team createTeam(DwmPrincipal principal, String code, String name, String description) {
        if (teamMapper.countByCode(code) > 0) {
            throw new DwmException(ErrorCode.BAD_REQUEST, "团队 code 已存在");
        }
        Team team = new Team();
        team.setCode(code);
        team.setName(name);
        team.setDescription(description);
        team.setCreatedBy(principal.getUserId());
        teamMapper.insert(team);

        TeamMember admin = new TeamMember();
        admin.setTeamId(team.getId());
        admin.setUserId(principal.getUserId());
        admin.setTeamRole(TeamRole.ADMIN.name());
        memberMapper.insert(admin);
        roleResolver.evict(principal.getUserId());

        auditService.record(team.getId(), "TEAM_CREATED", "team", String.valueOf(team.getId()),
                "INFO", Map.of("code", code));
        return team;
    }

    public List<Team> listTeams(DwmPrincipal principal) {
        if ("ADMIN".equalsIgnoreCase(principal.getGlobalRole())) {
            return teamMapper.findAll();
        }
        return teamMapper.findByUser(principal.getUserId());
    }

    public Team getTeam(DwmPrincipal principal, Long teamId) {
        accessGuard.require(teamId, TeamRole.VIEWER);
        return requireTeam(teamId);
    }

    @Transactional
    public Team updateTeam(DwmPrincipal principal, Long teamId, String name, String description) {
        accessGuard.require(teamId, TeamRole.ADMIN);
        Team team = requireTeam(teamId);
        team.setName(name);
        team.setDescription(description);
        teamMapper.update(team);
        auditService.record(teamId, "TEAM_UPDATED", "team", String.valueOf(teamId), "INFO", Map.of());
        return team;
    }

    @Transactional
    public Team setPaused(Long teamId, boolean paused) {
        accessGuard.require(teamId, TeamRole.ADMIN);
        requireTeam(teamId);
        teamMapper.updatePaused(teamId, paused);
        auditService.record(teamId, paused ? "TEAM_PAUSED" : "TEAM_RESUMED", "team",
                String.valueOf(teamId), "INFO", Map.of("paused", paused));
        return requireTeam(teamId);
    }

    @Transactional
    public void deleteTeam(DwmPrincipal principal, Long teamId) {
        accessGuard.require(teamId, TeamRole.ADMIN);
        requireTeam(teamId);
        memberMapper.deleteByTeam(teamId);
        teamMapper.delete(teamId);
        roleResolver.clear();
        auditService.record(teamId, "TEAM_DELETED", "team", String.valueOf(teamId), "INFO", Map.of());
    }

    public List<TeamMember> listMembers(DwmPrincipal principal, Long teamId) {
        accessGuard.require(teamId, TeamRole.VIEWER);
        requireTeam(teamId);
        return memberMapper.findByTeam(teamId);
    }

    @Transactional
    public TeamMember addMember(DwmPrincipal principal, Long teamId, String nickname, TeamRole role) {
        accessGuard.require(teamId, TeamRole.ADMIN);
        lockTeam(teamId);
        String key = nickname == null ? "" : nickname.trim();
        if (key.isEmpty()) {
            throw new DwmException(ErrorCode.BAD_REQUEST, "请输入用户昵称");
        }
        SysUser user = resolveUserByNickname(key);
        if (!user.isEnabled()) {
            throw new DwmException(ErrorCode.BAD_REQUEST, "用户已停用，无法加入团队");
        }
        if (memberMapper.countByTeamAndUser(teamId, user.getId()) > 0) {
            throw new DwmException(ErrorCode.BAD_REQUEST, "用户已是团队成员");
        }
        TeamMember member = new TeamMember();
        member.setTeamId(teamId);
        member.setUserId(user.getId());
        member.setTeamRole(role.name());
        memberMapper.insert(member);
        member.setUsername(user.getUsername());
        member.setNickname(user.getDisplayName());
        roleResolver.evict(user.getId());
        auditService.record(teamId, "TEAM_MEMBER_ADDED", "team_member", String.valueOf(member.getId()),
                "INFO", Map.of("userId", user.getId(), "nickname", key, "teamRole", role.name()));
        return member;
    }

    @Transactional
    public void removeMember(DwmPrincipal principal, Long teamId, Long userId) {
        accessGuard.require(teamId, TeamRole.ADMIN);
        lockTeam(teamId);
        String currentRole = memberMapper.findRole(teamId, userId);
        if (currentRole == null) {
            throw new DwmException(ErrorCode.NOT_FOUND, "成员不存在");
        }
        if (TeamRole.ADMIN.name().equals(currentRole) && memberMapper.countAdmins(teamId) <= 1) {
            throw new DwmException(ErrorCode.LAST_TEAM_ADMIN, "团队至少需要保留一名管理员，不能移除唯一的管理员");
        }
        memberMapper.delete(teamId, userId);
        roleResolver.evict(userId);
        auditService.record(teamId, "TEAM_MEMBER_REMOVED", "team_member", String.valueOf(userId),
                "INFO", Map.of("userId", userId));
    }

    @Transactional
    public void changeMemberRole(DwmPrincipal principal, Long teamId, Long userId, TeamRole role) {
        accessGuard.require(teamId, TeamRole.ADMIN);
        lockTeam(teamId);
        String currentRole = memberMapper.findRole(teamId, userId);
        if (currentRole == null) {
            throw new DwmException(ErrorCode.NOT_FOUND, "成员不存在");
        }
        if (TeamRole.ADMIN.name().equals(currentRole) && role != TeamRole.ADMIN
                && memberMapper.countAdmins(teamId) <= 1) {
            throw new DwmException(ErrorCode.LAST_TEAM_ADMIN, "团队至少需要保留一名管理员，不能将唯一的管理员改为其他角色");
        }
        memberMapper.updateRole(teamId, userId, role.name());
        roleResolver.evict(userId);
        auditService.record(teamId, "TEAM_MEMBER_ROLE_CHANGED", "team_member", String.valueOf(userId),
                "INFO", Map.of("userId", userId, "teamRole", role.name()));
    }

    /** 优先按昵称（display_name）匹配；未设置昵称的历史用户回退按用户名匹配。 */
    private SysUser resolveUserByNickname(String nickname) {
        List<SysUser> matches = userMapper.findByDisplayName(nickname);
        if (matches.isEmpty()) {
            SysUser byUsername = userMapper.findByUsernameIgnoreCase(nickname);
            if (byUsername != null) {
                return byUsername;
            }
            throw new DwmException(ErrorCode.NOT_FOUND, "未找到昵称为「" + nickname + "」的用户");
        }
        if (matches.size() > 1) {
            throw new DwmException(ErrorCode.BAD_REQUEST,
                    "存在多个昵称为「" + nickname + "」的用户，请先消除重名或联系管理员");
        }
        return matches.get(0);
    }

    private void lockTeam(Long teamId) {
        Team team = teamMapper.lockById(teamId);
        if (team == null) {
            throw new DwmException(ErrorCode.NOT_FOUND, "团队不存在");
        }
    }

    private Team requireTeam(Long teamId) {
        Team team = teamMapper.findById(teamId);
        if (team == null) {
            throw new DwmException(ErrorCode.NOT_FOUND, "团队不存在");
        }
        return team;
    }
}
