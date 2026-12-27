package com.akatsuki.keren_job.controller;

import com.akatsuki.keren_job.domain.Account;
import com.akatsuki.keren_job.service.AuthService;
import com.akatsuki.keren_job.service.UserMessageException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;

import java.util.function.Supplier;

@Controller
class AuthController {

    static final String SESSION_USER = "kerenJobUserId";

    private final AuthService authService;

    AuthController(AuthService authService) {
        this.authService = authService;
    }

    @GetMapping("/login")
    String loginPage(HttpServletRequest request) {
        return userId(request) == null ? "login" : "redirect:/board";
    }

    @PostMapping("/api/auth/login")
    String login(@RequestParam(required = false) String email,
                 @RequestParam(required = false) String password,
                 HttpServletRequest request,
                 Model model) {
        return submit(() -> authService.login(email, password, clientAddress(request)), email, request, model);
    }

    @PostMapping("/api/auth/register")
    String register(@RequestParam(required = false) String email,
                    @RequestParam(required = false) String password,
                    HttpServletRequest request,
                    Model model) {
        return submit(() -> authService.register(email, password, clientAddress(request)), email, request, model);
    }

    @PostMapping("/api/auth/logout")
    String logout(HttpServletRequest request) {
        HttpSession session = request.getSession(false);
        if (session != null) {
            session.invalidate();
        }
        return "redirect:/";
    }

    private String submit(Supplier<Account> action, String email, HttpServletRequest request, Model model) {
        try {
            Account account = action.get();
            HttpSession session = request.getSession(true);
            request.changeSessionId();
            session.setAttribute(SESSION_USER, account.id());
            return "redirect:/board";
        } catch (UserMessageException e) {
            model.addAttribute("error", e.getMessage());
            model.addAttribute("email", email == null ? "" : email);
            return "login";
        }
    }

    static String userId(HttpServletRequest request) {
        HttpSession session = request.getSession(false);
        Object id = session == null ? null : session.getAttribute(SESSION_USER);
        return id == null ? null : id.toString();
    }

    /**
     * The visitor's address, for the per-address limits. The pod is only reachable through the
     * Cloudflare tunnel, which sets {@code X-Forwarded-For} to the real client; the socket peer
     * is the tunnel itself, so it is only a fallback.
     */
    static String clientAddress(HttpServletRequest request) {
        String forwarded = request.getHeader("X-Forwarded-For");
        if (forwarded != null && !forwarded.isBlank()) {
            int comma = forwarded.indexOf(',');
            return (comma < 0 ? forwarded : forwarded.substring(0, comma)).trim();
        }
        return request.getRemoteAddr();
    }
}
