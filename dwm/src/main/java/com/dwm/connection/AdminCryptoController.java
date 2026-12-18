package com.dwm.connection;

import com.dwm.common.ApiResponse;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

@RestController
@RequestMapping("/admin/crypto")
@PreAuthorize("hasRole('ADMIN')")
public class AdminCryptoController {

    private final ReencryptService reencryptService;

    public AdminCryptoController(ReencryptService reencryptService) {
        this.reencryptService = reencryptService;
    }

    @PostMapping("/reencrypt")
    public ApiResponse<Void> reencrypt() {
        reencryptService.start();
        return ApiResponse.ok(null);
    }

    @GetMapping("/status")
    public ApiResponse<Map<Integer, Long>> status() {
        return ApiResponse.ok(reencryptService.status());
    }
}
