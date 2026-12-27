package com.phoenix.management;

import java.io.IOException;
import java.util.List;
import java.util.Set;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

@RestController
public class InvoiceController {

    private static final Logger log = LoggerFactory.getLogger(InvoiceController.class);
    private static final Set<String> TYPES = Set.of("application/pdf", "image/jpeg", "image/png");

    private final OllamaClient ollama;
    private final InvoiceProcessor processor;
    private final LiteParseService liteParse;

    public InvoiceController(OllamaClient ollama, InvoiceProcessor processor, LiteParseService liteParse) {
        this.ollama = ollama;
        this.processor = processor;
        this.liteParse = liteParse;
    }

    @PostMapping("/api/invoices/extract")
    public InvoiceProcessor.Result extract(@RequestParam("file") MultipartFile file) throws IOException {
        String type = file.getContentType();
        if (file.isEmpty() || type == null || !TYPES.contains(type))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Upload a PDF, JPG or PNG");

        byte[] bytes = file.getBytes();
        String text = liteParse.toMarkdown(bytes, type);
        // Accuracy first: the model always gets the image as well as the OCR text
        InvoiceProcessor.Result result = attempt("text+image", text, ollama.toImages(bytes, type));
        if (result == null)
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY,
                    "Extraction failed or timed out. Check the app log.");
        return result;
    }

    private InvoiceProcessor.Result attempt(String pass, String text, List<String> images) {
        long start = System.currentTimeMillis();
        try {
            return processor.process(ollama.extract(text, images), ollama.model() + " (" + pass + ")");
        } catch (RuntimeException e) {
            log.warn("{} pass failed: {}", pass, e.getMessage());
            return null;
        } finally {
            log.info("{} pass took {} ms", pass, System.currentTimeMillis() - start);
        }
    }
}