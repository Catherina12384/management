package com.phoenix.management;

import java.io.IOException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Map;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

import tools.jackson.databind.json.JsonMapper;

/** Re-checks edited values and saves approved invoices to a folder until the database exists. */
@RestController
public class ReviewController {

    private final InvoiceProcessor processor;
    private final Path folder;
    private final JsonMapper mapper = JsonMapper.builder().build();

    public ReviewController(InvoiceProcessor processor,
            @Value("${review.folder:approved}") String folder) {
        this.processor = processor;
        this.folder = Path.of(folder);
    }

    @PostMapping("/api/invoices/check")
    public InvoiceProcessor.Result check(@RequestBody Invoice invoice) {
        return processor.process(invoice, "reviewed");
    }

    // The custom header stops other websites from posting here with your saved login
    @PostMapping(value = "/api/invoices/approve", headers = "X-Review=1")
    public Map<String, String> approve(@RequestParam("file") MultipartFile file,
            @RequestParam("data") String data,
            @RequestParam(name = "override", defaultValue = "false") boolean override)
            throws IOException {
        var result = processor.process(mapper.readValue(data, Invoice.class), "reviewed");
        var invoice = result.invoice();
        if (blank(invoice.supplierGstin()) || blank(invoice.invoiceNumber()))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Supplier GSTIN and invoice number are required");
        if (result.needsReview() && !override)
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_CONTENT, "Checks still fail");

        String key = (invoice.supplierGstin() + "_" + invoice.invoiceNumber())
                .replaceAll("[^A-Za-z0-9_-]", "-");
        String extension = switch (String.valueOf(file.getContentType())) {
            case "application/pdf" -> ".pdf";
            case "image/png" -> ".png";
            default -> ".jpg";
        };
        Files.createDirectories(folder);
        try {
            // CREATE_NEW refuses to overwrite, so the same invoice can't be approved twice
            Files.writeString(folder.resolve(key + ".json"), mapper.writeValueAsString(result),
                    StandardOpenOption.CREATE_NEW);
        } catch (FileAlreadyExistsException e) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Already approved");
        }
        Files.write(folder.resolve(key + extension), file.getBytes());
        return Map.of("saved", key);
    }

    private static boolean blank(String s) {
        return s == null || s.isBlank();
    }
}