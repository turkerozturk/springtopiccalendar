package com.turkerozturk.dtt.mobile;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.UUID;

// Browser requests pass the usual login and CSRF checks. The other route uses the mobile bearer filter.
@RestController
@RequestMapping({"/transfer/items", "/api/mobile/v1/transfer"})
@RequiredArgsConstructor
public class TransferController {
    private final TransferStore store;

    @ExceptionHandler(ResponseStatusException.class)
    public ResponseEntity<Void> error(ResponseStatusException failure) {
        var response = ResponseEntity.status(failure.getStatusCode());
        if (failure.getReason() != null && List.of("file-name", "empty", "length").contains(failure.getReason()))
            response.header("X-DTT-Transfer-Error", failure.getReason());
        return response.build();
    }

    @GetMapping
    public List<TransferStore.Item> list(@RequestHeader("X-DTT-Database") String database) throws IOException {
        return store.list(database);
    }

    @PostMapping(value = "/text", consumes = MediaType.TEXT_PLAIN_VALUE)
    public TransferStore.Item sendText(@RequestHeader("X-DTT-Database") String database,
                                       HttpServletRequest request) throws IOException {
        return store.save(database, null, request.getContentLengthLong(), request.getInputStream());
    }

    @PostMapping(value = "/file", consumes = MediaType.APPLICATION_OCTET_STREAM_VALUE)
    public TransferStore.Item upload(@RequestHeader("X-DTT-Database") String database,
                                     @RequestParam(required = false) String name,
                                     @RequestHeader(value = "X-DTT-Filename", required = false) String encoded,
                                     HttpServletRequest request) throws IOException {
        // Older clients still send the name in the query. New clients keep it out of URLs.
        if (encoded != null) {
            try {
                var raw = java.util.Base64.getUrlDecoder().decode(encoded);
                name = StandardCharsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(raw)).toString();
            } catch (IllegalArgumentException | java.nio.charset.CharacterCodingException invalid) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "file-name");
            }
        }
        if (name == null) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "file-name");
        return store.save(database, name, request.getContentLengthLong(), request.getInputStream());
    }

    @GetMapping("/{id}/text")
    public Map<String, String> text(@RequestHeader("X-DTT-Database") String database, @PathVariable UUID id)
            throws IOException {
        return Map.of("text", store.text(database, id));
    }

    // Plain browser download links carry the expected database in the URL instead of a custom header.
    @GetMapping("/{id}/file")
    public void download(@RequestHeader(value = "X-DTT-Database", required = false) String database,
                         @RequestParam(required = false) String db, @PathVariable UUID id,
                         HttpServletResponse response) throws IOException {
        try (var open = store.open(database == null ? db : database, id, false)) {
            response.setHeader("Cache-Control", "no-store");
            response.setHeader("X-Content-Type-Options", "nosniff");
            response.setHeader(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment()
                    .filename(open.item().name(), StandardCharsets.UTF_8).build().toString());
            response.setContentType(MediaType.APPLICATION_OCTET_STREAM_VALUE);
            response.setContentLengthLong(open.item().size());
            open.data().transferTo(response.getOutputStream());
        }
    }

    @PostMapping("/{id}/delete")
    public Map<String, Boolean> delete(@RequestHeader("X-DTT-Database") String database, @PathVariable UUID id)
            throws IOException {
        store.delete(database, id);
        return Map.of("ok", true);
    }
}
