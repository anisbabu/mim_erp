package com.mim.erp.sales;

import com.mim.erp.common.ApiException;
import com.mim.erp.common.DocLinkSigner;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.net.URI;
import java.util.Map;
import java.util.UUID;

/**
 * Warehouse gate-pass QR scan. The QR printed on a token holds {@code /public/dc/<signed token>}; that
 * address stays public only to send the phone on to the ERP page {@code /gate/<token>}, which needs a login.
 * Seeing the token needs any login; confirming the pickup needs the INVENTORY role (SecurityConfig), so a
 * customer or anyone else who scans the QR can't mark the goods as taken.
 */
@RestController
public class PublicChallanController {
    private final DocLinkSigner signer;
    private final SalesService service;

    public PublicChallanController(DocLinkSigner signer, SalesService service) {
        this.signer = signer;
        this.service = service;
    }

    /** Old and new printed QR codes: hand over to the logged-in gate page. Nothing is shown or changed here. */
    @GetMapping("/public/dc/{token}")
    public ResponseEntity<Void> open(@PathVariable String token) {
        verify(token);
        return ResponseEntity.status(HttpStatus.FOUND).location(URI.create("/gate/" + token)).build();
    }

    @GetMapping("/api/gate/{token}")
    public Map<String, Object> view(@PathVariable String token) {
        return service.gateView(verify(token));
    }

    @PostMapping("/api/gate/{token}/collect")
    public Map<String, Object> collect(@PathVariable String token) {
        return service.markCollected(verify(token));
    }

    private UUID verify(String token) {
        DocLinkSigner.Payload p = signer.verify(token);
        if (!"DC_VERIFY".equals(p.kind())) throw new ApiException("Invalid link");
        return p.id();
    }
}
