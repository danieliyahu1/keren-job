package com.akatsuki.keren_job.controller;

import com.akatsuki.keren_job.service.TailorService;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.io.ByteArrayOutputStream;
import java.io.IOException;

import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.model;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.view;

@ExtendWith(MockitoExtension.class)
class TailorControllerTest {

    @Mock
    private TailorService tailorService;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.standaloneSetup(new TailorController(tailorService)).build();
    }

    @Test
    void returnsTheTailoredCvForAPdf() throws Exception {
        when(tailorService.tailor(contains("Java developer"), anyString())).thenReturn("tailored cv");

        mockMvc.perform(multipart("/api/tailor")
                        .file(pdf("Java developer"))
                        .param("job", "Backend engineer"))
                .andExpect(status().isOk())
                .andExpect(view().name("fragments/response :: response"))
                .andExpect(model().attribute("responseText", "tailored cv"));
    }

    @Test
    void rejectsAFileThatIsNotAPdf() throws Exception {
        mockMvc.perform(multipart("/api/tailor")
                        .file(new MockMultipartFile("cvFile", "cv.docx",
                                "application/msword", "not a pdf".getBytes()))
                        .param("job", "Backend engineer"))
                .andExpect(status().isOk())
                .andExpect(view().name("fragments/error :: error"))
                .andExpect(model().attribute("message", "Please upload a PDF file."));

        verifyNoInteractions(tailorService);
    }

    @Test
    void rejectsAnEmptyFile() throws Exception {
        mockMvc.perform(multipart("/api/tailor")
                        .file(new MockMultipartFile("cvFile", "cv.pdf",
                                "application/pdf", new byte[0]))
                        .param("job", "Backend engineer"))
                .andExpect(status().isOk())
                .andExpect(view().name("fragments/error :: error"))
                .andExpect(model().attribute("message", "Choose a PDF file to upload."));

        verifyNoInteractions(tailorService);
    }

    private static MockMultipartFile pdf(String text) throws IOException {
        try (PDDocument document = new PDDocument()) {
            PDPage page = new PDPage();
            document.addPage(page);
            try (PDPageContentStream content = new PDPageContentStream(document, page)) {
                content.beginText();
                content.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 12);
                content.newLineAtOffset(50, 700);
                content.showText(text);
                content.endText();
            }
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            document.save(out);
            return new MockMultipartFile("cvFile", "cv.pdf", "application/pdf", out.toByteArray());
        }
    }
}
