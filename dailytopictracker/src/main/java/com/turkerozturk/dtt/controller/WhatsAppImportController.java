package com.turkerozturk.dtt.controller;

import com.turkerozturk.dtt.imports.WhatsAppImportService;
import com.turkerozturk.dtt.imports.WhatsAppImportService.*;
import com.turkerozturk.dtt.imports.WhatsAppReader;
import com.turkerozturk.dtt.imports.WhatsAppReader.*;
import com.turkerozturk.dtt.mobile.MobileSync;
import com.turkerozturk.dtt.mobile.TransferStore;
import jakarta.servlet.http.HttpSession;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import java.io.IOException;
import java.util.*;

@Controller
@RequestMapping("/imports/whatsapp")
@RequiredArgsConstructor
public class WhatsAppImportController {
    private final TransferStore transfers;
    private final MobileSync sync;
    private final WhatsAppImportService importer;
    private static final String KEY = WhatsAppImportController.class.getName();

    private record Draft(String database, UUID token, Batch batch, Options options, Report preview) {}
    public record Mapping(UUID token, Options options) {}
    public record Ticket(UUID token) {}
    public record Summary(String file,String name,int count,int skipped,String first,String last) {}
    public record Loaded(UUID token,List<Summary> chats,List<String> ignored,List<Topic> topics) {}
    public record Preview(UUID token,Report report) {}

    @GetMapping
    public String page(Model model) throws IOException {
        String database = sync.identity();
        model.addAttribute("database",database);
        model.addAttribute("sources",transfers.list(database).stream()
                .filter(f->f.name().matches("(?is).*\\.(zip|txt)")).toList());
        return "imports/whatsapp";
    }

    private static String sample(Message m) {
        String line = m.at().toString().replace('T',' ')+" · "+m.sender()+": "+m.body();
        return line.length()<=160 ? line : line.substring(0,160)+"…";
    }

    @PostMapping("/read")
    @ResponseBody
    public Loaded read(@RequestParam String database,@RequestParam Order order,
                       @RequestParam(required=false) List<MultipartFile> files,
                       @RequestParam(required=false) List<UUID> transfer,HttpSession session) throws IOException {
        sync.checkIdentity(database);
        var reader = new WhatsAppReader(order);
        if (files!=null) for (var file:files) {
            try (var in=file.getInputStream()) {
                reader.add(file.getOriginalFilename(),in,file.getSize());
            }
        }
        if (transfer!=null) for (var id:transfer) {
            try (var open=transfers.open(database,id,false)) {
                reader.add(open.item().name(),open.data(),open.item().size());
            }
        }
        Batch batch = reader.finish();
        var summary = batch.chats().stream().map(c -> new Summary(c.file(),c.name(),c.messages().size(),c.skipped(),
                sample(c.messages().get(0)),sample(c.messages().get(c.messages().size()-1)))).toList();
        Draft draft = new Draft(database,UUID.randomUUID(),batch,null,null);
        session.setAttribute(KEY,draft);
        return new Loaded(draft.token(),summary,batch.ignored(),importer.choices());
    }

    private Draft current(HttpSession session,UUID token) {
        if (!(session.getAttribute(KEY) instanceof Draft draft) || !draft.token().equals(token))
            throw new Invalid("expired");
        sync.checkIdentity(draft.database());
        return draft;
    }

    @PostMapping("/preview")
    @ResponseBody
    public Preview preview(@RequestBody Mapping mapping,HttpSession session) {
        Draft draft = current(session,mapping.token());
        Report report = importer.preview(draft.batch(),mapping.options());
        Draft next = new Draft(draft.database(),UUID.randomUUID(),draft.batch(),mapping.options(),report);
        session.setAttribute(KEY,next);
        return new Preview(next.token(),report);
    }

    @PostMapping("/apply")
    @ResponseBody
    public Report apply(@RequestBody Ticket ticket,HttpSession session) {
        Draft draft = current(session,ticket.token());
        if (draft.preview()==null) throw new Invalid("expired");
        Report result = importer.apply(draft.database(),draft.batch(),draft.options(),draft.preview());
        if (session.getAttribute(KEY)==draft) session.removeAttribute(KEY);
        return result;
    }

    @PostMapping("/cancel")
    @ResponseBody
    public Map<String,Boolean> cancel(@RequestBody Ticket ticket,HttpSession session) {
        if (session.getAttribute(KEY) instanceof Draft draft && draft.token().equals(ticket.token()))
            session.removeAttribute(KEY);
        return Map.of("ok",true);
    }

    @ExceptionHandler(Invalid.class)
    public ResponseEntity<?> invalid(Invalid e) {
        return ResponseEntity.badRequest().body(Map.of("error",e.getMessage()));
    }

    @ExceptionHandler(IOException.class)
    public ResponseEntity<?> invalidFile() {
        return ResponseEntity.badRequest().body(Map.of("error","format"));
    }
}
