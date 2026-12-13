package com.mim.erp.common;

import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import javax.imageio.ImageIO;
import java.io.ByteArrayInputStream;
import java.util.Base64;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Small pictures (employee photo, customer photo, security cheque), one per owner and kind, kept in the database. */
@Component
public class PictureStore {

    public enum Owner {
        EMPLOYEE("employee_id"), CUSTOMER("customer_id");
        private final String column;
        Owner(String column) { this.column = column; }
    }

    public record Picture(String contentType, byte[] data) {}

    private static final int MAX_BYTES = 2 * 1024 * 1024;
    private static final Pattern PREFIX = Pattern.compile("^data:(image/(?:jpeg|png));base64,");

    private final JdbcTemplate jdbc;

    public PictureStore(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    /** @param dataUrl null = leave as it is, blank = remove, otherwise a JPG / PNG data URL */
    public void save(Owner owner, UUID ownerId, String kind, String dataUrl) {
        if (dataUrl == null) return;
        if (dataUrl.isBlank()) {
            jdbc.update("delete from picture where " + owner.column + " = ? and kind = ?", ownerId, kind);
            return;
        }
        Matcher m = PREFIX.matcher(dataUrl);
        if (!m.find()) throw new ApiException("The picture must be a JPG or PNG file");
        if (dataUrl.length() > MAX_BYTES / 3 * 4 + 100) throw new ApiException("The picture is too large (max 2 MB)");
        byte[] data;
        try {
            data = Base64.getDecoder().decode(dataUrl.substring(m.end()));
            if (ImageIO.read(new ByteArrayInputStream(data)) == null) throw new IllegalArgumentException("not a picture");
        } catch (Exception e) {
            throw new ApiException("The picture could not be read. Choose another file.");
        }
        jdbc.update("insert into picture (" + owner.column + ", kind, content_type, picture_data) values (?,?,?,?) "
                + "on conflict (" + owner.column + ", kind) do update set content_type = excluded.content_type, "
                + "picture_data = excluded.picture_data, updated_at = now()",
            ownerId, kind, m.group(1), data);
    }

    public Picture find(Owner owner, UUID ownerId, String kind) {
        return jdbc.query("select content_type, picture_data from picture where " + owner.column + " = ? and kind = ?",
            (rs, i) -> new Picture(rs.getString(1), rs.getBytes(2)), ownerId, kind).stream().findFirst().orElse(null);
    }

    public boolean exists(Owner owner, UUID ownerId, String kind) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
            "select exists (select 1 from picture where " + owner.column + " = ? and kind = ?)", Boolean.class, ownerId, kind));
    }

    /** The picture itself, or 204 when there is none. */
    public ResponseEntity<byte[]> response(Owner owner, UUID ownerId, String kind) {
        Picture p = find(owner, ownerId, kind);
        if (p == null) return ResponseEntity.noContent().build();
        return ResponseEntity.ok().contentType(MediaType.parseMediaType(p.contentType()))
            .cacheControl(CacheControl.noStore()).body(p.data());
    }
}
