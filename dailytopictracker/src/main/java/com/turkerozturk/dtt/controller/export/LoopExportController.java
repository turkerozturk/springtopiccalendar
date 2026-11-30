package com.turkerozturk.dtt.controller.export;

import com.turkerozturk.dtt.component.AppTimeZoneProvider;
import com.turkerozturk.dtt.exports.LoopExportService;
import com.turkerozturk.dtt.service.TopicListCriteria;
import com.turkerozturk.dtt.service.TopicListService;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseBody;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.nio.file.Files;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.List;

@Controller
@RequestMapping("/export/loop")
@RequiredArgsConstructor
public class LoopExportController {
    private final LoopExportService exporter;
    private final TopicListService topicList;
    private final AppTimeZoneProvider timeZone;

    @GetMapping
    public String page(@RequestParam(required = false) Long topicId, Model model) {
        if (topicId != null) model.addAttribute("initial", exporter.topic(topicId));
        return "exports/loop";
    }

    @GetMapping("/topics")
    @ResponseBody
    public TopicPage browse(@RequestParam(defaultValue = "") String q, @RequestParam(defaultValue = "0") int page) {
        if (q.length() > 160 || page < 0) throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        var criteria = new TopicListCriteria(q, null, page, null, null, null, null, null, null, null, null, null, null);
        var results = topicList.browse(TopicListService.ALL_CATEGORIES, criteria, null);
        return new TopicPage(results.getContent(), results.getNumber(), results.hasNext());
    }

    @PostMapping("/download")
    public void download(@RequestParam List<Long> ids, HttpServletResponse response) throws SQLException, IOException {
        var temp = Files.createTempFile("dtt-loop-export-", ".db");
        try {
            exporter.writeBackup(ids, temp);
            String filename = "dtt-loop-habits-" + LocalDate.now(timeZone.getZoneId()) + ".db";
            response.setContentType(MediaType.APPLICATION_OCTET_STREAM_VALUE);
            response.setHeader(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename(filename).build().toString());
            response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
            response.setContentLengthLong(Files.size(temp));
            Files.copy(temp, response.getOutputStream());
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    public record TopicPage(List<TopicListService.TopicRow> topics, int page, boolean hasNext) {}
}
