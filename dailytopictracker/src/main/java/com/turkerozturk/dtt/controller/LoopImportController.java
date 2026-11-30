package com.turkerozturk.dtt.controller;

import com.turkerozturk.dtt.imports.LoopBackupReader;
import com.turkerozturk.dtt.imports.LoopImportService;
import jakarta.servlet.http.HttpSession;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.ConcurrencyFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.io.IOException;
import java.util.UUID;

@Controller
@RequestMapping("/imports/loop")
@RequiredArgsConstructor
public class LoopImportController {
    private static final String DRAFT = LoopImportController.class.getName() + ".draft";
    private static final String RETURN = "redirect:/imports/loop";
    private final LoopBackupReader reader;
    private final LoopImportService importer;

    @GetMapping
    public String page(HttpSession session, Model model) {
        if (session.getAttribute(DRAFT) instanceof Draft draft) {
            model.addAttribute("draft", draft);
        }
        return "imports/loop";
    }

    @PostMapping("/preview")
    public String preview(@RequestParam("backup") MultipartFile upload, HttpSession session, RedirectAttributes redirect) {
        session.removeAttribute(DRAFT);
        if (upload.isEmpty() || upload.getSize() > LoopBackupReader.MAX_BYTES) {
            redirect.addFlashAttribute("error", "Choose a Loop backup under the upload limit.");
            return RETURN;
        }
        try (var input = upload.getInputStream()) {
            var backup = reader.read(input);
            var preview = importer.preview(backup);
            session.setAttribute(DRAFT, new Draft(UUID.randomUUID().toString(), backup, preview));
        } catch (LoopBackupReader.InvalidBackup e) {
            redirect.addFlashAttribute("error", e.getMessage());
        } catch (IOException e) {
            redirect.addFlashAttribute("error", "The uploaded file could not be read.");
        }
        return RETURN;
    }

    @PostMapping("/apply")
    public String apply(@RequestParam String token, HttpSession session, RedirectAttributes redirect) {
        if (!(session.getAttribute(DRAFT) instanceof Draft draft) || !draft.token.equals(token)
                || draft.backup.habits().isEmpty()) {
            redirect.addFlashAttribute("error", "The preview is unavailable. Upload the backup again.");
            return RETURN;
        }
        try {
            var result = importer.apply(draft.backup, draft.preview);
            session.removeAttribute(DRAFT);
            redirect.addFlashAttribute("result", result);
        } catch (ResponseStatusException e) {
            if (e.getStatusCode() != HttpStatus.CONFLICT) throw e;
            var updated = importer.preview(draft.backup);
            session.setAttribute(DRAFT, new Draft(UUID.randomUUID().toString(), draft.backup, updated));
            redirect.addFlashAttribute("error", e.getReason());
        } catch (ConcurrencyFailureException e) {
            redirect.addFlashAttribute("error", "DTT is busy. Try confirming the import again.");
        }
        return RETURN;
    }

    @PostMapping("/cancel")
    public String cancel(HttpSession session) {
        session.removeAttribute(DRAFT);
        return RETURN;
    }

    @ExceptionHandler(MaxUploadSizeExceededException.class)
    public String oversized(RedirectAttributes redirect) {
        redirect.addFlashAttribute("error", "The backup exceeds DTT's upload limit.");
        return RETURN;
    }

    public record Draft(String token, LoopBackupReader.Backup backup, LoopImportService.Preview preview) {}
}
