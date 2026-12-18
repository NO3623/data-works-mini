package com.dwm.user;

import com.dwm.common.ApiResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/users")
@PreAuthorize("hasRole('ADMIN')")
public class UserController {

    private final UserService userService;

    public UserController(UserService userService) {
        this.userService = userService;
    }

    @GetMapping
    public ApiResponse<List<SysUser>> list() {
        return ApiResponse.ok(userService.listUsers());
    }

    @GetMapping("/{id}")
    public ApiResponse<SysUser> get(@PathVariable Long id) {
        return ApiResponse.ok(userService.findUser(id));
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<SysUser> create(@Valid @RequestBody CreateUserRequest request) {
        return ApiResponse.ok(userService.createUser(
                request.username(), request.password(), request.displayName(), request.globalRole()));
    }

    @PatchMapping("/{id}/enabled")
    public ApiResponse<Void> updateEnabled(@PathVariable Long id,
                                           @Valid @RequestBody EnabledRequest request) {
        userService.updateEnabled(id, request.enabled());
        return ApiResponse.ok(null);
    }

    @PatchMapping("/{id}/role")
    public ApiResponse<Void> updateRole(@PathVariable Long id,
                                        @Valid @RequestBody RoleRequest request) {
        userService.updateGlobalRole(id, request.globalRole());
        return ApiResponse.ok(null);
    }

    public record CreateUserRequest(
            @NotBlank @Size(min = 3, max = 64) String username,
            @NotBlank @Size(min = 8, max = 128) String password,
            String displayName,
            String globalRole) {
    }

    public record EnabledRequest(boolean enabled) {
    }

    public record RoleRequest(@NotBlank String globalRole) {
    }
}
