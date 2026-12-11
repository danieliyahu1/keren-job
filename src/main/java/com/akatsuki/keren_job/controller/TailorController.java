package com.akatsuki.keren_job.controller;

import com.akatsuki.keren_job.service.TailorService;
import com.akatsuki.keren_job.service.UserMessageException;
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

    TailorController(TailorService tailorService) {
        this.tailorService = tailorService;
    }

    @PostMapping("/api/tailor")
    String tailor(@RequestParam(value = "cvFile", required = false) MultipartFile cvFile,
                  @RequestParam(value = "job", required = false) String job,
                  Model model) {
        try {
            String cv = readPdf(cvFile);
            if (cv.isBlank()) {
                throw new UserMessageException("This PDF has no text. Upload a text-based PDF.");
            }
            log.info("Tailor requested: cvLength={} jobLength={}",
                    cv.length(), job == null ? 0 : job.length());
            model.addAttribute("responseText", tailorService.tailor(cv, job));
            return "fragments/response :: response";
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
