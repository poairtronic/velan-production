package com.velan.production.iam.api;

import com.velan.production.iam.internal.application.AuthService;
import com.velan.production.shared.error.ErrorCode;
import com.velan.production.shared.error.UnauthorizedException;
import com.velan.production.shared.security.AuthenticatedUser;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/auth")
public class AuthController {

    private final AuthService authService;

    public AuthController(AuthService authService) {
        this.authService = authService;
    }

    @PostMapping("/login")
    public AuthTokenResponse login(@Valid @RequestBody LoginRequest request) {
        return switch (authService.login(request.login(), request.password())) {
            case AuthService.LoginResult.Success s -> s.response();
            case AuthService.LoginResult.Failure ignored ->
                    throw new UnauthorizedException(ErrorCode.ERR_UNAUTHORIZED, "Invalid credentials");
        };
    }

    @PostMapping("/refresh")
    public AuthTokenResponse refresh(@Valid @RequestBody RefreshRequest request) {
        return switch (authService.refresh(request.refreshToken())) {
            case AuthService.RefreshResult.Success s -> s.response();
            case AuthService.RefreshResult.Failure ignored ->
                    throw new UnauthorizedException(ErrorCode.ERR_UNAUTHORIZED, "Invalid refresh token");
        };
    }

    @PostMapping("/logout")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void logout(@Valid @RequestBody LogoutRequest request) {
        authService.logout(request.refreshToken(), request.allSessionsOrFalse());
    }

    @PostMapping("/change-password")
    public AuthTokenResponse changePassword(
            @AuthenticationPrincipal AuthenticatedUser user,
            @Valid @RequestBody ChangePasswordRequest request) {
        if (user == null) {
            throw new UnauthorizedException(ErrorCode.ERR_UNAUTHORIZED, "Authentication required");
        }
        return authService.changePassword(user.userId(), request.currentPassword(), request.newPassword());
    }

    @GetMapping("/me")
    public MeResponse me(@AuthenticationPrincipal AuthenticatedUser user) {
        if (user == null) {
            throw new UnauthorizedException(ErrorCode.ERR_UNAUTHORIZED, "Authentication required");
        }
        return authService.me(user.userId());
    }
}
