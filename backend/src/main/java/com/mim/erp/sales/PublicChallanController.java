package com.mim.erp.sales;

import com.mim.erp.common.ApiException;
import com.mim.erp.common.DocLinkSigner;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.net.URI;
import java.time.Duration;
import java.util.List;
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
    private final DeliveryChallanRepository challans;

    public PublicChallanController(DocLinkSigner signer, SalesService service, DeliveryChallanRepository challans) {
        this.signer = signer;
        this.service = service;
        this.challans = challans;
    }

    /** Old and new printed QR codes: hand over to the logged-in gate page. Nothing is shown or changed here. */
    @GetMapping("/public/dc/{token}")
    public ResponseEntity<Void> open(@PathVariable String token) {
        verify(token);
        return ResponseEntity.status(HttpStatus.FOUND).location(URI.create("/gate/" + token)).build();
    }

    /**
     * Second way in, without the camera: warehouse staff type only the number of the token (1 for TN#000001)
     * and get the same signed link the QR holds, so the page and the confirm rules are exactly the same.
     */
    @GetMapping("/api/gate/find")
    public Map<String, String> find(@RequestParam String no) {
        String digits = no.replaceAll("[^0-9]", "").replaceFirst("^0+", "");
        if (digits.isEmpty()) throw new ApiException("Type the token number");
        if (digits.length() > 9) throw new ApiException("No token with number " + digits);
        String tokenNo = "TN#" + String.format("%06d", Long.parseLong(digits));
        List<String> ids = challans.findIdsByTokenNo(tokenNo);
        if (ids.isEmpty()) ids = challans.findIdsByTokenDigits(digits);   // the first tokens were SC#…
        if (ids.isEmpty()) throw new ApiException("No token with number " + tokenNo);
        if (ids.size() > 1) throw new ApiException("More than one token has number " + digits);
        return Map.of("token", signer.sign("DC_VERIFY", UUID.fromString(ids.get(0)), List.of(), "en", Duration.ofDays(1)));
    }

    @GetMapping("/api/gate/{token}")
    public Map<String, Object> view(@PathVariable String token) {
        return service.gateView(verify(token));
    }

    @PostMapping("/api/gate/{token}/collect")
    public Map<String, Object> collect(@PathVariable String token) {
        return service.markCollected(verify(token));
    }

    /** Change product before pickup — the service lets only the salesperson of the sale, the person who entered it, an accounts officer of the shop, a manager or an admin do it. */
    @PostMapping("/api/gate/{token}/change")
    public Map<String, Object> change(@PathVariable String token, @org.springframework.web.bind.annotation.RequestBody SalesDtos.ChangeTokenRequest req) {
        return service.changeTokenProducts(verify(token), req);
    }

    private UUID verify(String token) {
        DocLinkSigner.Payload p = signer.verify(token);
        if (!"DC_VERIFY".equals(p.kind())) throw new ApiException("Invalid link");
        return p.id();
    }
}
