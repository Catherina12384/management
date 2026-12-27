package com.phoenix.management;

import java.io.IOException;
import java.util.Set;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

@RestController
@ConditionalOnProperty(name = "gemini.enabled", havingValue = "true")
public class InvoiceController {

    private static final Set<String> TYPES = Set.of("application/pdf", "image/jpeg", "image/png");

    private final GeminiClient gemini;
    private final InvoiceProcessor processor;
    private final LiteParseService liteParse;
    private final boolean imageFallback;
    private final String model;
    private final String fallback;

    public InvoiceController(GeminiClient gemini, InvoiceProcessor processor,
            LiteParseService liteParse,
            @Value("${extraction.image-fallback}") boolean imageFallback,
            @Value("${gemini.model}") String model,
            @Value("${gemini.fallback-model}") String fallback) {
        this.gemini = gemini;
        this.processor = processor;
        this.liteParse = liteParse;
        this.imageFallback = imageFallback;
        this.model = model;
        this.fallback = fallback;
    }

    @PostMapping("/api/invoices/extract")
    public InvoiceProcessor.Result extract(@RequestParam("file") MultipartFile file) throws IOException {
        String type = file.getContentType();
        if (file.isEmpty() || type == null || !TYPES.contains(type))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Upload a PDF, JPG or PNG");

        byte[] bytes = file.getBytes();
        String text = liteParse.toMarkdown(bytes, type);
        InvoiceProcessor.Result first = attempt(model, text, null, type);
        if (first != null && !first.needsReview()) return first;

        InvoiceProcessor.Result second = attempt(fallback, text, imageFallback ? bytes : null, type);
        if (first == null && second == null)
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "Extraction failed, try again");
        if (second == null) return first;
        return first == null || second.issues().size() <= first.issues().size() ? second : first;
    }

    private InvoiceProcessor.Result attempt(String name, String text, byte[] bytes, String type) {
        try {
            return processor.process(gemini.extract(name, text, bytes, type), name);
        } catch (RuntimeException e) {
            org.slf4j.LoggerFactory.getLogger(getClass()).warn("{} failed: {}", name, e.getMessage());
            return null;
        }
    }
}
