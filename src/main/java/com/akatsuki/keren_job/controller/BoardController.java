package com.akatsuki.keren_job.controller;

import com.akatsuki.keren_job.service.BoardService;
import com.akatsuki.keren_job.service.UserMessageException;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.util.Optional;

@Controller
class BoardController {

    private static final String LOGIN_REDIRECT = "redirect:/login";

    private final BoardService boardService;

    BoardController(BoardService boardService) {
        this.boardService = boardService;
    }

    @GetMapping("/board")
    String board(HttpServletRequest request, Model model) {
        return renderBoard(AuthController.userId(request), model, null);
    }

    @PostMapping("/api/board/cv")
    String uploadCv(HttpServletRequest request,
                    @RequestParam(value = "cvFile", required = false) MultipartFile cvFile,
                    Model model) {
        String userId = AuthController.userId(request);
        if (userId == null) {
            return LOGIN_REDIRECT;
        }
        try {
            boardService.uploadCv(userId,
                    cvFile == null ? null : cvFile.getOriginalFilename(),
                    cvFile == null ? null : cvFile.getBytes());
            return "redirect:/board";
        } catch (UserMessageException e) {
            return renderBoard(userId, model, e.getMessage());
        } catch (IOException e) {
            return renderBoard(userId, model, "This DOCX file could not be read. Try another file.");
        }
    }

    @ExceptionHandler(MaxUploadSizeExceededException.class)
    String uploadTooLarge(HttpServletRequest request, Model model) {
        return renderBoard(AuthController.userId(request), model, BoardService.CV_TOO_LARGE);
    }

    @PostMapping("/api/board/auto-apply")
    String autoApply(HttpServletRequest request,
                     @RequestParam(value = "enabled", required = false) String enabled) {
        String userId = AuthController.userId(request);
        if (userId == null) {
            return LOGIN_REDIRECT;
        }
        boardService.setAutoApply(userId, "on".equalsIgnoreCase(enabled) || "true".equalsIgnoreCase(enabled));
        return "redirect:/board";
    }

    private String renderBoard(String userId, Model model, String error) {
        Optional<BoardService.Board> board = boardService.board(userId);
        if (board.isEmpty()) {
            return LOGIN_REDIRECT;
        }
        model.addAttribute("board", board.get());
        if (error != null) {
            model.addAttribute("error", error);
        }
        return "board";
    }
}
