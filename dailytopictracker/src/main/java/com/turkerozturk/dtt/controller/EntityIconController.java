package com.turkerozturk.dtt.controller;

import com.turkerozturk.dtt.helper.EntityIcons;
import lombok.RequiredArgsConstructor;
import org.springframework.core.io.Resource;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.time.Duration;

import static org.springframework.http.HttpStatus.BAD_REQUEST;

@RestController
@RequestMapping("/entity-icons")
@RequiredArgsConstructor
public class EntityIconController {
    private final EntityIcons icons;

    @GetMapping("/catalog")
    public EntityIcons.Results catalog(@RequestParam(defaultValue = "") String q,
                                       @RequestParam(defaultValue = "") String set,
                                       @RequestParam(defaultValue = "0") int page) {
        if (q.length() > 100 || page < 0 || set.length() > 40) throw new ResponseStatusException(BAD_REQUEST);
        return icons.search(set, q, page);
    }

    @GetMapping("/image")
    public ResponseEntity<Resource> image(@RequestParam String key) throws IOException {
        if (key.length() > 100) return ResponseEntity.notFound().build();
        var image = icons.image(key);
        if (image == null) return ResponseEntity.notFound().build();

        var cache = image.custom() ? CacheControl.noStore() : CacheControl.maxAge(Duration.ofDays(1)).cachePrivate();
        // Icon SVGs are served as isolated images even when their URL is opened directly.
        return ResponseEntity.ok().contentType(image.type()).cacheControl(cache)
                .header("Content-Security-Policy", "default-src 'none'; style-src 'unsafe-inline'; sandbox")
                .header("X-Content-Type-Options", "nosniff")
                .body(image.resource());
    }
}
