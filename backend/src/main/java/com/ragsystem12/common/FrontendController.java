package com.ragsystem12.common;

import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;

/** Vue history routes when the built frontend is served from the application jar. */
@Controller
public class FrontendController {
    @GetMapping({"/", "/login", "/chat", "/knowledge", "/favorites", "/feedback", "/profile", "/403",
            "/admin", "/admin/overview", "/admin/knowledge", "/admin/feedback", "/admin/tasks", "/admin/users",
            "/admin/settings", "/admin/logs"})
    public String index() { return "forward:/index.html"; }
}
