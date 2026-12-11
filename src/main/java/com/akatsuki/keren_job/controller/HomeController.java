package com.akatsuki.keren_job.controller;

import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;

@Controller
class HomeController {

    // Changes on every deploy, so the stylesheet URL changes with it and no CDN
    // or browser cache can keep serving the previous design.
    private final String assetVersion = Long.toString(System.currentTimeMillis());

    @GetMapping("/")
    String index(Model model) {
        model.addAttribute("assetVersion", assetVersion);
        return "index";
    }
}
