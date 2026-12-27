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

import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.UnknownHostException;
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
     * The visitor's address, for the per-address limits, or {@code null} when it cannot be named.
     *
     * <p>{@code X-Forwarded-For} is only read when the request arrives from a private address, which
     * is what a proxy inside the cluster (the Cloudflare tunnel) looks like: a client that reached the
     * app from outside cannot present a private source address, so it cannot choose its own key by
     * sending the header. When the peer is that proxy and it forwarded no visitor address, this returns
     * null instead of the proxy's own address: grouping every visitor under one address would turn the
     * per-address limit into a way to lock the whole site out.</p>
     */
    static String clientAddress(HttpServletRequest request) {
        String peer = request.getRemoteAddr();
        if (!isInternal(peer)) {
            return peer;
        }
        String forwarded = request.getHeader("X-Forwarded-For");
        if (forwarded == null || forwarded.isBlank()) {
            return null;
        }
        int comma = forwarded.indexOf(',');
        String first = (comma < 0 ? forwarded : forwarded.substring(0, comma)).trim();
        return first.isEmpty() ? null : first;
    }

    /** Loopback and the private ranges, which is where a proxy inside the cluster connects from. */
    private static boolean isInternal(String address) {
        if (address == null || address.isBlank()) {
            return false;
        }
        try {
            InetAddress peer = InetAddress.getByName(plainHost(address));
            return peer.isLoopbackAddress() || peer.isSiteLocalAddress() || peer.isLinkLocalAddress()
                    || isUniqueLocal(peer);
        } catch (UnknownHostException e) {
            return false;
        }
    }

    /** fc00::/7, the IPv6 unique-local range, which {@link InetAddress} has no predicate for. */
    private static boolean isUniqueLocal(InetAddress address) {
        byte[] bytes = address.getAddress();
        return address instanceof Inet6Address && bytes.length == 16 && (bytes[0] & 0xfe) == 0xfc;
    }

    /** Strips the brackets of an IPv6 literal and the ::ffff: prefix of an IPv4-mapped one. */
    private static String plainHost(String address) {
        int end = address.startsWith("[") ? address.indexOf(']') : -1;
        String host = end < 0 ? address : address.substring(1, end);
        return host.startsWith("::ffff:") ? host.substring("::ffff:".length()) : host;
    }
}
