package com.phoenix.management;

import java.io.IOException;
import java.util.Map;
import java.util.Set;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

/** Used while Gemini is on hold: returns only what LiteParse read. */
@RestController
@ConditionalOnProperty(name = "gemini.enabled", havingValue = "false", matchIfMissing = true)
public class OcrController {

    private static final Set<String> TYPES = Set.of("application/pdf", "image/jpeg", "image/png");

    private final LiteParseService liteParse;

    public OcrController(LiteParseService liteParse) {
        this.liteParse = liteParse;
    }

    @PostMapping("/api/invoices/extract")
    public Map<String, String> extract(@RequestParam("file") MultipartFile file) throws IOException {
        String type = file.getContentType();
        if (file.isEmpty() || type == null || !TYPES.contains(type))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Upload a PDF, JPG or PNG");
        return Map.of("markdown", liteParse.toMarkdown(file.getBytes(), type));
    }
}
