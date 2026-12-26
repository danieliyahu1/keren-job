package com.akatsuki.keren_job.controller;

import com.akatsuki.keren_job.service.JobMatches;
import com.akatsuki.keren_job.service.SearchJobs;
import com.akatsuki.keren_job.service.TailorService;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.Optional;
import java.util.stream.Stream;

import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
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

    @Mock
    private SearchJobs searchJobs;

    private final MockHttpSession session = new MockHttpSession();
    private MockMvc mockMvc;

    private void matchedJob() {
        when(searchJobs.matchedJob(session.getId(), "search-1", 1)).thenReturn(Optional.of(
                new JobMatches.Job("Backend Engineer", "Acme", "", "", "", "https://hiremetech.com/job/123",
                        "", "Build Spring services.")));
    }

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.standaloneSetup(new TailorController(tailorService, searchJobs)).build();
    }

    @Test
    @DisplayName("returns the tailored CV when the PDF and the job are valid")
    void returnsTheTailoredCvForAPdf() throws Exception {
        matchedJob();
        when(tailorService.tailor(contains("Java developer"),
                eq("Backend Engineer at Acme\nPosting: https://hiremetech.com/job/123\n\nBuild Spring services.")))
                .thenReturn("tailored cv");

        mockMvc.perform(multipart("/api/tailor")
                        .file(pdf("cv.pdf", "Java developer"))
                        .session(session).param("searchId", "search-1").param("matchIndex", "1"))
                .andExpect(status().isOk())
                .andExpect(view().name("fragments/tailored :: tailored"))
                .andExpect(model().attribute("responseText", "tailored cv"));
    }

    @Test
    @DisplayName("accepts a PDF whose extension is uppercase")
    void acceptsAnUppercasePdfExtension() throws Exception {
        matchedJob();
        when(tailorService.tailor(anyString(), anyString())).thenReturn("tailored cv");

        mockMvc.perform(multipart("/api/tailor")
                        .file(pdf("CV.PDF", "Java developer"))
                        .session(session).param("searchId", "search-1").param("matchIndex", "1"))
                .andExpect(status().isOk())
                .andExpect(view().name("fragments/tailored :: tailored"));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("invalidUploads")
    @DisplayName("rejects an invalid upload with a user-facing message")
    void rejectsInvalidUploads(String caseName, String message, MockMultipartFile file) throws Exception {
        assertRejected(message, file == null ? new MockMultipartFile[0] : new MockMultipartFile[]{file});
    }

    @Test
    @DisplayName("shows the raw failure and the contact hint when the model fails")
    void showsTheFailureWithContactHint() throws Exception {
        matchedJob();
        when(tailorService.tailor(anyString(), anyString()))
                .thenThrow(new RuntimeException("OpenCode prompt returned HTTP 502"));

        assertErrorResponse("OpenCode prompt returned HTTP 502\n\nPlease reach Daniel.",
                pdf("cv.pdf", "Java developer"));
    }

    @Test
    @DisplayName("rejects a missing or expired match without sending the CV to OpenCode")
    void missingMatchDoesNotTailorTheCv() throws Exception {
        assertRejected("This match is no longer available. Search again to tailor your CV.",
                pdf("cv.pdf", "Java developer"));
    }

    static Stream<Arguments> invalidUploads() {
        return Stream.of(
                Arguments.of("not a PDF", "Please upload a PDF file.",
                        new MockMultipartFile("cvFile", "cv.docx",
                                "application/msword", "not a pdf".getBytes())),
                Arguments.of("missing file", "Choose a PDF file to upload.", null),
                Arguments.of("empty file", "Choose a PDF file to upload.",
                        new MockMultipartFile("cvFile", "cv.pdf",
                                "application/pdf", new byte[0])),
                Arguments.of("malformed PDF", "This PDF could not be read. Try another file.",
                        new MockMultipartFile("cvFile", "cv.pdf",
                                "application/pdf", "not a real pdf".getBytes())),
                Arguments.of("scanned PDF", "This PDF has no text. Upload a text-based PDF.",
                        new MockMultipartFile("cvFile", "cv.pdf",
                                "application/pdf", pdfWithoutText())));
    }

    private void assertRejected(String message, MockMultipartFile... files) throws Exception {
        assertErrorResponse(message, files);
        verifyNoInteractions(tailorService);
    }

    private void assertErrorResponse(String message, MockMultipartFile... files) throws Exception {
        var request = multipart("/api/tailor").session(session).param("searchId", "search-1").param("matchIndex", "1");
        for (MockMultipartFile file : files) {
            request.file(file);
        }

        mockMvc.perform(request)
                .andExpect(status().isOk())
                .andExpect(view().name("fragments/error :: error"))
                .andExpect(model().attribute("message", message));
    }

    private static MockMultipartFile pdf(String filename, String text) throws IOException {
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
            return file(filename, document);
        }
    }

    private static byte[] pdfWithoutText() {
        try (PDDocument document = new PDDocument()) {
            document.addPage(new PDPage());
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            document.save(out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static MockMultipartFile file(String filename, PDDocument document) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        document.save(out);
        return new MockMultipartFile("cvFile", filename, "application/pdf", out.toByteArray());
    }
}
