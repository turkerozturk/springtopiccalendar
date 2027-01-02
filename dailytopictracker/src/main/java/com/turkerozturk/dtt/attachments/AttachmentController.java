package com.turkerozturk.dtt.attachments;

import com.turkerozturk.dtt.component.AppTimeZoneProvider;
import com.turkerozturk.dtt.controller.web.PageReturnPath;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.format.DateTimeFormatter;

@Controller
@RequestMapping("/attachments")
@RequiredArgsConstructor
public class AttachmentController {
    private static final DateTimeFormatter TIMESTAMP = DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm:ss z");
    private final AttachmentStorage storage;
    private final AttachmentSettings settings;
    private final AppTimeZoneProvider clock;

    @GetMapping("/images")
    public String images(Model model) {
        model.addAttribute("limitMiB", settings.limitMiB());
        model.addAttribute("zone", clock.getZoneId().getId());
        return "attachments/images";
    }

    @GetMapping("/images/catalog")
    @ResponseBody
    public java.util.List<AttachmentStorage.ImageRow> imageCatalog() {
        return storage.images();
    }

    @GetMapping("/{kind}/{ownerId}")
    public String list(@PathVariable String kind, @PathVariable long ownerId,
                       @RequestParam(defaultValue = "9223372036854775807") long before,
                       @RequestParam(required = false) String editReturn, Model model) {
        var owner = AttachmentOwner.parse(kind);
        String title = storage.ownerTitle(owner, ownerId);
        var files = storage.list(owner, ownerId, before);
        int count = storage.pageSize();
        model.addAttribute("owner", owner);
        model.addAttribute("editReturn", topicEditBack(owner, ownerId, editReturn));
        model.addAttribute("ownerId", ownerId);
        model.addAttribute("ownerTitle", title);
        model.addAttribute("files", files.stream().limit(count).toList());
        dates(model, files);
        model.addAttribute("limitMiB", settings.limitMiB());
        model.addAttribute("latest", before != Long.MAX_VALUE);
        if (files.size() > count) model.addAttribute("older", files.get(count - 1).id());
        return "attachments/index";
    }

    @GetMapping("/entry/{ownerId}/panel")
    public String entryPanel(@PathVariable long ownerId,
                             @RequestParam(defaultValue = "9223372036854775807") long before, Model model) {
        storage.ownerTitle(AttachmentOwner.ENTRY, ownerId);
        var page = storage.links(AttachmentOwner.ENTRY, ownerId, before);
        model.addAttribute("page", page);
        dates(model, page.files());
        model.addAttribute("total", storage.count(AttachmentOwner.ENTRY, ownerId));
        model.addAttribute("ownerId", ownerId);
        model.addAttribute("latest", before != Long.MAX_VALUE);
        return "attachments/entry-panel :: listing";
    }

    @GetMapping("/{kind}/{ownerId}/links")
    public String links(@PathVariable String kind, @PathVariable long ownerId,
                        @RequestParam(defaultValue = "9223372036854775807") long before, Model model) {
        var owner = AttachmentOwner.parse(kind);
        model.addAttribute("ownerTitle", storage.ownerTitle(owner, ownerId));
        model.addAttribute("owner", owner);
        model.addAttribute("ownerId", ownerId);
        model.addAttribute("page", storage.links(owner, ownerId, before));
        return "attachments/links :: dialogContent";
    }

    @PostMapping(value = "/{kind}/{ownerId}/file", consumes = MediaType.APPLICATION_OCTET_STREAM_VALUE)
    @ResponseBody
    @ResponseStatus(HttpStatus.CREATED)
    public Created upload(@PathVariable String kind, @PathVariable long ownerId,
                          @RequestHeader("X-Attachment-Name") String encodedName,
                          @RequestHeader(value = "X-Attachment-Modified", required = false) Long modified,
                          HttpServletRequest request) throws IOException {
        String name;
        try {
            name = URLDecoder.decode(encodedName, StandardCharsets.UTF_8);
        } catch (IllegalArgumentException failure) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid filename");
        }
        var attachment = storage.upload(AttachmentOwner.parse(kind), ownerId, name, modified,
                request.getContentLengthLong(), request.getInputStream());
        return new Created(attachment.id(), attachment.filename());
    }

    @GetMapping("/file/{id}")
    public String preview(@PathVariable long id, @RequestParam(defaultValue = "auto") String mode,
                          @RequestParam(defaultValue = "false") boolean embedded,
                          @RequestParam(required = false) String editReturn, Model model) {
        var file = storage.find(id);
        model.addAttribute("file", file);
        if (!embedded) {
            model.addAttribute("ownerTitle", storage.ownerTitle(file.owner(), file.ownerId()));
            if (file.owner() == AttachmentOwner.ENTRY) {
                var entry = storage.entryOwner(file.ownerId());
                if (entry != null) {
                    model.addAttribute("entryOwner", entry);
                    model.addAttribute("entryDay", Instant.ofEpochMilli(entry.day()).atZone(clock.getZoneId()).toLocalDate());
                }
            }
        }
        model.addAttribute("editReturn", topicEditBack(file.owner(), file.ownerId(), editReturn));
        model.addAttribute("uploaded", format(file.uploadedAt()));
        if (file.fileModifiedAt() != null) model.addAttribute("modified", format(file.fileModifiedAt()));
        try {
            var path = file.file();
            if ("hex".equals(mode)) {
                model.addAttribute("preview", AttachmentPreview.hex(path));
            } else if ("text".equals(mode) || "text/plain".equals(file.mime())) {
                model.addAttribute("preview", AttachmentPreview.text(path));
            } else if ("application/zip".equals(file.mime()) || "zip".equals(mode)) {
                model.addAttribute("preview", AttachmentPreview.zip(path));
            } else if (file.mime().endsWith("wordprocessingml.document")) {
                model.addAttribute("preview", OfficeAttachmentPreview.word(path));
                model.addAttribute("previewLabel", "Document text");
            } else if (file.mime().endsWith("spreadsheetml.sheet")) {
                model.addAttribute("sheet", OfficeAttachmentPreview.excel(path));
            }
        } catch (IOException failure) {
            model.addAttribute("previewError", "The file could not be read in this preview format.");
        }
        boolean annotate = !embedded && "annotate".equals(mode) && file.image();
        model.addAttribute("annotate", annotate);
        model.addAttribute("limitMiB", settings.limitMiB());
        model.addAttribute("inlineMedia", (annotate || "auto".equals(mode)) && (file.image() || file.audio()));
        return embedded ? "attachments/preview :: content" : "attachments/preview";
    }

    @GetMapping("/file/{id}/content")
    public ResponseEntity<Resource> media(@PathVariable long id) {
        var file = storage.find(id);
        if (!file.image() && !file.audio()) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        return fileResponse(file, MediaType.parseMediaType(file.mime()), ContentDisposition.inline().build());
    }

    @GetMapping("/file/{id}/download")
    public ResponseEntity<Resource> download(@PathVariable long id) {
        var file = storage.find(id);
        return fileResponse(file, MediaType.APPLICATION_OCTET_STREAM,
                ContentDisposition.attachment().filename(file.filename(), StandardCharsets.UTF_8).build());
    }

    @PostMapping("/file/{id}/delete")
    public String delete(@PathVariable long id, @RequestParam(required = false) String editReturn,
                         RedirectAttributes redirect) {
        var file = storage.find(id);
        String back = topicEditBack(file.owner(), file.ownerId(), editReturn);
        if (back != null) redirect.addAttribute("editReturn", back);
        storage.remove(id);
        return "redirect:/attachments/" + file.owner().key() + "/" + file.ownerId();
    }

    private static String topicEditBack(AttachmentOwner owner, long ownerId, String value) {
        return owner == AttachmentOwner.TOPIC ? PageReturnPath.topicEditBack(value, ownerId) : null;
    }

    private ResponseEntity<Resource> fileResponse(AttachmentStorage.Attachment file, MediaType type, ContentDisposition disposition) {
        return ResponseEntity.ok().contentType(type)
                .cacheControl(CacheControl.noStore())
                .header(HttpHeaders.CONTENT_DISPOSITION, disposition.toString())
                .body(new FileSystemResource(file.file()));
    }

    public record FileTimes(String uploaded, String modified) {}

    private void dates(Model model, java.util.List<AttachmentStorage.Attachment> files) {
        var times = new java.util.HashMap<Long, FileTimes>();
        var stamp = TIMESTAMP.withZone(clock.getZoneId());
        for (var file : files) {
            times.put(file.id(), new FileTimes(stamp.format(Instant.ofEpochMilli(file.uploadedAt())),
                    file.fileModifiedAt() == null ? null : stamp.format(Instant.ofEpochMilli(file.fileModifiedAt()))));
        }
        model.addAttribute("fileTimes", times);
    }

    private String format(long millis) {
        return TIMESTAMP.withZone(clock.getZoneId()).format(Instant.ofEpochMilli(millis));
    }

    public record Created(long id, String filename) {}
}
