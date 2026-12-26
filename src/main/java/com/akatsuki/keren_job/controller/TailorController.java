package com.akatsuki.keren_job.controller;

import com.akatsuki.keren_job.service.SearchJobs;
import com.akatsuki.keren_job.service.TailorService;
import com.akatsuki.keren_job.service.UserMessageException;
import jakarta.servlet.http.HttpSession;
import lombok.extern.slf4j.Slf4j;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.util.Locale;

@Slf4j
@Controller
class TailorController {

    private final TailorService tailorService;
    private final SearchJobs searchJobs;

    TailorController(TailorService tailorService, SearchJobs searchJobs) {
        this.tailorService = tailorService;
        this.searchJobs = searchJobs;
    }

    @PostMapping("/api/tailor")
    String tailor(@RequestParam(value = "cvFile", required = false) MultipartFile cvFile,
                  @RequestParam(value = "searchId", required = false) String searchId,
                  @RequestParam(value = "matchIndex", defaultValue = "-1") int matchIndex,
                  HttpSession session, Model model) {
        try {
            String cv = readPdf(cvFile);
            if (cv.isBlank()) {
                throw new UserMessageException("This PDF has no text. Upload a text-based PDF.");
            }
            var job = searchJobs.matchedJob(session.getId(), searchId, matchIndex)
                    .orElseThrow(() -> new UserMessageException("This match is no longer available. Search again to tailor your CV."));
            log.info("Tailor requested: cvLength={}", cv.length());
            model.addAttribute("responseText", tailorService.tailor(cv, job.tailoringContext()));
            return "fragments/tailored :: tailored";
        } catch (UserMessageException e) {
            model.addAttribute("message", e.getMessage());
            return "fragments/error :: error";
        } catch (Exception e) {
            log.error("Tailoring failed", e);
            model.addAttribute("message", SearchController.failureMessage(e));
            return "fragments/error :: error";
        }
    }

    private static String readPdf(MultipartFile file) {
        if (file == null || file.isEmpty()) {
            throw new UserMessageException("Choose a PDF file to upload.");
        }
        String name = file.getOriginalFilename();
        if (name == null || !name.toLowerCase(Locale.ROOT).endsWith(".pdf")) {
            throw new UserMessageException("Please upload a PDF file.");
        }
        try (PDDocument document = Loader.loadPDF(file.getBytes())) {
            return new PDFTextStripper().getText(document);
        } catch (IOException e) {
            throw new UserMessageException("This PDF could not be read. Try another file.");
        }
    }
}
