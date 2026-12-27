package com.akatsuki.keren_job.controller;

import com.akatsuki.keren_job.service.AutoApplyPauseService;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;

/** The public page behind the board's pause link: stops auto-apply without signing in. */
@Controller
class PauseController {

    private final AutoApplyPauseService pauseService;

    PauseController(AutoApplyPauseService pauseService) {
        this.pauseService = pauseService;
    }

    /** Asks first: a GET changes nothing, so a link scanner fetching the page cannot pause by accident. */
    @GetMapping("/pause-auto-apply")
    String ask(@RequestParam(required = false) String token, Model model) {
        model.addAttribute("token", trimmed(token));
        return "pause";
    }

    @PostMapping("/api/pause-auto-apply")
    String pause(@RequestParam(required = false) String token, Model model) {
        model.addAttribute("token", trimmed(token));
        model.addAttribute("paused", pauseService.pause(token));
        return "pause";
    }

    private static String trimmed(String token) {
        return token == null ? "" : token.trim();
    }
}
