package com.akatsuki.keren_job.controller;

import com.akatsuki.keren_job.opencode.OpenCodeAgentClient.Field;
import com.akatsuki.keren_job.opencode.OpenCodeAgentClient.Form;
import com.akatsuki.keren_job.opencode.OpenCodeAgentClient.Outcome;
import com.akatsuki.keren_job.service.JobMatches;
import com.akatsuki.keren_job.service.OpenCodeService;
import com.akatsuki.keren_job.service.SearchJobs;
import com.akatsuki.keren_job.service.UserMessageException;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import jakarta.validation.Valid;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpHeaders;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.util.MultiValueMap;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Slf4j
@Controller
class SearchController {

    static final String CONTACT_HINT = "Please reach Daniel.";
    static final String GONE_MESSAGE = "This search is no longer available. Please try again.";
    private static final String FORM_ID_PARAM = "__formId";
    private static final String CUSTOM_PREFIX = "__custom_";

    private final SearchJobs searchJobs;
    private final OpenCodeService openCodeService;

    SearchController(SearchJobs searchJobs, OpenCodeService openCodeService) {
        this.searchJobs = searchJobs;
        this.openCodeService = openCodeService;
    }

    @PostMapping("/api/search")
    String search(@Valid SearchRequest request, BindingResult result, HttpSession session, Model model) {
        if (result.hasErrors()) {
            return error(result.getFieldError().getDefaultMessage(), model);
        }

        String query = request.query();
        String jobId = searchJobs.startSearch(session.getId(), query);
        log.info("Search requested: queryLength={} jobId={}", query.length(), jobId);
        return pending(jobId, model);
    }

    @PostMapping("/api/search/answer")
    String answer(@RequestParam MultiValueMap<String, String> fields, HttpSession session, Model model) {
        Map<String, Object> values = toAnswer(fields, openCodeService.pendingForm(session.getId()));
        log.info("Form answer submitted for keys={}", values.keySet());
        return pending(searchJobs.startAnswer(session.getId(), values), model);
    }

    @GetMapping("/api/search/{jobId}")
    String poll(@PathVariable String jobId, Model model, HttpServletResponse response) {
        response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
        return switch (searchJobs.state(jobId).orElse(null)) {
            // A running job needs no new markup. Keep the existing bubble in place.
            case SearchJobs.State.Running running -> {
                response.setStatus(HttpServletResponse.SC_NO_CONTENT);
                yield null;
            }
            case SearchJobs.State.Done done -> render(jobId, done.outcome(), model);
            case SearchJobs.State.Failed failed -> error(failedMessage(failed.error()), model);
            case null -> error(GONE_MESSAGE, model);
        };
    }

    private String render(String jobId, Outcome outcome, Model model) {
        return switch (outcome) {
            case Outcome.Answer answer -> {
                JobMatches matches = JobMatches.fromAnswer(answer.text());
                model.addAttribute("responseText", matches.message());
                model.addAttribute("jobs", matches.jobs());
                model.addAttribute("searchId", jobId);
                yield "fragments/response :: response";
            }
            case Outcome.Question question -> {
                model.addAttribute("form", question.form());
                yield "fragments/question :: question";
            }
            case Outcome.Error e -> error(withContactHint(e.detail()), model);
        };
    }

    private static String pending(String jobId, Model model) {
        model.addAttribute("pollUrl", "/api/search/" + jobId);
        return "fragments/pending :: pending";
    }

    private static String error(String message, Model model) {
        model.addAttribute("message", message);
        return "fragments/error :: error";
    }

    private static String failedMessage(Throwable error) {
        return error instanceof UserMessageException ? error.getMessage() : failureMessage(error);
    }

    /** Shows the failure exactly as it came back, then tells the user who to reach. */
    static String failureMessage(Throwable error) {
        String detail = error.getMessage();
        if (detail == null || detail.isBlank()) {
            detail = error.getClass().getSimpleName();
        }
        return withContactHint(detail);
    }

    static String withContactHint(String detail) {
        String text = detail == null || detail.isBlank() ? "Something went wrong." : detail;
        return text + "\n\n" + CONTACT_HINT;
    }

    private static Map<String, Object> toAnswer(MultiValueMap<String, String> fields, Form form) {
        Map<String, Object> values = new LinkedHashMap<>();
        fields.forEach((key, rawValues) -> {
            if (FORM_ID_PARAM.equals(key) || key.startsWith(CUSTOM_PREFIX)
                    || rawValues == null || rawValues.isEmpty()) {
                return;
            }
            if (rawValues.size() > 1) {
                values.put(key, new ArrayList<>(rawValues));
            } else {
                values.put(key, toScalar(rawValues.get(0)));
            }
        });

        if (form != null) {
            for (Field field : form.fields()) {
                String custom = firstNonBlank(fields.get(CUSTOM_PREFIX + field.key()));
                if (custom == null) {
                    continue;
                }
                addCustomAnswer(values, field, custom);
            }
        }
        return values;
    }

    private static void addCustomAnswer(Map<String, Object> values, Field field, String custom) {
        if ("multiselect".equals(field.type())) {
            List<String> combined = new ArrayList<>();
            Object existing = values.get(field.key());
            if (existing instanceof List<?> list) {
                list.forEach(value -> combined.add(String.valueOf(value)));
            } else if (existing != null) {
                combined.add(String.valueOf(existing));
            }
            combined.add(custom);
            values.put(field.key(), combined);
        } else {
            values.put(field.key(), custom);
        }
    }

    private static String firstNonBlank(List<String> values) {
        if (values == null) {
            return null;
        }
        return values.stream().filter(value -> value != null && !value.isBlank())
                .findFirst().orElse(null);
    }

    private static Object toScalar(String value) {
        if ("on".equals(value) || "true".equals(value)) {
            return Boolean.TRUE;
        }
        return value;
    }
}
