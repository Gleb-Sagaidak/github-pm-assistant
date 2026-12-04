package cz.cvut.pmassistant.config;

import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;

/**
 * The web UI is a single page: the routes it draws itself are answered with its {@code index.html}, so a reload or a
 * link to {@code /w/...} opens the page instead of a 404. Files and the API are not affected.
 */
@Controller
class SpaController {

	@GetMapping({ "/", "/signin", "/workspaces", "/workspaces/new", "/w/**" })
	String page() {
		return "forward:/index.html";
	}
}
