package com.phoenix.management;

import java.time.Duration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;
import org.springframework.web.server.ResponseStatusException;

/** Sends the invoice to the Docker OCR service (LiteParse + OCRia Nano). */
@Service
public class LiteParseService {

    private record OcrResponse(String markdown) {
    }

    private final RestClient http;

    public LiteParseService(@Value("${ocr.url}") String url) {
        var factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofSeconds(5));
        factory.setReadTimeout(Duration.ofSeconds(200)); // allows for one queued job
        http = RestClient.builder().requestFactory(factory).baseUrl(url).build();
    }

    public String toMarkdown(byte[] file, String mimeType) {
        String name = switch (mimeType) {
            case "application/pdf" -> "input.pdf";
            case "image/png" -> "input.png";
            default -> "input.jpg";
        };
        var body = new LinkedMultiValueMap<String, Object>();
        body.add("file", new ByteArrayResource(file) {
            @Override
            public String getFilename() {
                return name;
            }
        });
        try {
            OcrResponse response = http.post().uri("/ocr")
                    .contentType(MediaType.MULTIPART_FORM_DATA)
                    .body(body)
                    .retrieve()
                    .body(OcrResponse.class);
            if (response == null || response.markdown() == null)
                throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "Empty OCR response");
            return response.markdown();
        } catch (RestClientResponseException e) {
            HttpStatus status = e.getStatusCode().is4xxClientError()
                    ? HttpStatus.UNPROCESSABLE_CONTENT : HttpStatus.BAD_GATEWAY;
            throw new ResponseStatusException(status, "OCR could not process this file", e);
        } catch (ResourceAccessException e) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                    "OCR service is not reachable. Is Docker running?", e);
        }
    }
}
