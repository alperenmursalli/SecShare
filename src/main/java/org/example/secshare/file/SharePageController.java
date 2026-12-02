package org.example.secshare.file;

import org.example.secshare.file.dto.PublicShareMetaResponse;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.util.HtmlUtils;

/**
 * Server-rendered landing page for the short public share URL {@code /s/<token>}.
 *
 * <p>Rendering the file name on the server (instead of forwarding to a JS-only page) lets the
 * link work without JavaScript and lets chat apps / crawlers show a real preview of what is
 * being shared. The download itself is still driven by {@code /share-link.js} against the
 * existing public JSON API.
 */
@RestController
public class SharePageController {

    private final FileShareService fileShareService;

    public SharePageController(FileShareService fileShareService) {
        this.fileShareService = fileShareService;
    }

    /**
     * Strict Content-Security-Policy for this page. {@code script-src 'self'} (with no
     * {@code 'unsafe-inline'}) means an injected inline handler such as {@code <img onerror=...>}
     * cannot execute even if a future change reintroduces an encoding gap. The page is written
     * with an external script only, so it keeps working under this policy. {@code img-src 'self'
     * data:} and {@code object-src 'none'} close off other common injection sinks.
     */
    private static final String CSP =
            "default-src 'self'; script-src 'self'; style-src 'self' 'unsafe-inline'; "
                    + "img-src 'self' data:; object-src 'none'; base-uri 'none'; frame-ancestors 'none'";

    @GetMapping(value = "/s/{token}", produces = MediaType.TEXT_HTML_VALUE)
    public ResponseEntity<String> page(@PathVariable("token") String token) {
        PublicShareMetaResponse meta;
        try {
            meta = fileShareService.getPublicMeta(token);
        } catch (ResponseStatusException e) {
            return html(HttpStatus.NOT_FOUND, unavailablePage("This link does not exist."));
        }
        if (!meta.available()) {
            return html(HttpStatus.OK, unavailablePage("This link has expired or is no longer available."));
        }

        return html(HttpStatus.OK, filePage(token, meta));
    }

    /** Every response from this page carries the CSP and nosniff headers (defense in depth). */
    private ResponseEntity<String> html(HttpStatus status, String body) {
        return ResponseEntity.status(status)
                .contentType(MediaType.TEXT_HTML)
                .header("Content-Security-Policy", CSP)
                .header("X-Content-Type-Options", "nosniff")
                .body(body);
    }

    private String filePage(String token, PublicShareMetaResponse meta) {
        // Context-aware output encoding. The file name and content type are attacker-controlled
        // (the uploader picks them), so every spot they land in is encoded for its context:
        //   - HTML text context  -> <title>, <h1>, the meta line
        //   - HTML attribute      -> og:title content, the data-token attribute
        // HtmlUtils.htmlEscape escapes & < > " ' which is correct for both an element body and a
        // double-quoted attribute value. The file name is never placed in a JS/URL context.
        String safeName = HtmlUtils.htmlEscape(meta.fileName());
        String safeToken = HtmlUtils.htmlEscape(token);
        String metaLine = formatSize(meta.sizeBytes())
                + (meta.contentType() != null ? " · " + HtmlUtils.htmlEscape(meta.contentType()) : "");

        return "<!DOCTYPE html>\n"
                + "<html lang=\"en\">\n<head>\n"
                + "<meta charset=\"UTF-8\">\n"
                + "<meta name=\"viewport\" content=\"width=device-width, initial-scale=1.0\">\n"
                + "<title>SecShare — " + safeName + "</title>\n"
                + "<meta property=\"og:title\" content=\"" + safeName + "\">\n"
                + "<link rel=\"icon\" type=\"image/svg+xml\" href=\"/favicon.svg\">\n"
                + STYLE
                + "</head>\n"
                + "<body data-token=\"" + safeToken + "\" data-needs-password=\"" + meta.needsPassword() + "\">\n"
                + "<div class=\"card\">\n"
                + "  <div class=\"brand\">SecShare</div>\n"
                + "  <div class=\"body\">\n"
                + "    <div class=\"file-icon\">📄</div>\n"
                + "    <h1 id=\"fileName\">" + safeName + "</h1>\n"
                + "    <div class=\"sub\">" + metaLine + "</div>\n"
                + "    <div class=\"field" + (meta.needsPassword() ? "" : " hidden") + "\" id=\"pwField\">\n"
                + "      <label for=\"password\">This file is password protected</label>\n"
                + "      <input type=\"password\" id=\"password\" placeholder=\"Enter password\">\n"
                + "    </div>\n"
                + "    <button id=\"downloadBtn\">Download</button>\n"
                + "    <div id=\"msg\" class=\"msg\"></div>\n"
                + "    <div class=\"foot\"><a href=\"/\">Powered by SecShare</a></div>\n"
                + "  </div>\n"
                + "</div>\n"
                + "<script src=\"/share-link.js\"></script>\n"
                + "</body>\n</html>\n";
    }

    private String unavailablePage(String message) {
        return "<!DOCTYPE html>\n<html lang=\"en\">\n<head>\n"
                + "<meta charset=\"UTF-8\">\n"
                + "<meta name=\"viewport\" content=\"width=device-width, initial-scale=1.0\">\n"
                + "<title>SecShare</title>\n"
                + "<link rel=\"icon\" type=\"image/svg+xml\" href=\"/favicon.svg\">\n"
                + STYLE
                + "</head>\n<body>\n"
                + "<div class=\"card\">\n  <div class=\"brand\">SecShare</div>\n"
                + "  <div class=\"body\">\n"
                + "    <div class=\"state\">" + message + "</div>\n"
                + "    <div class=\"foot\"><a href=\"/\">Go to SecShare</a></div>\n"
                + "  </div>\n</div>\n</body>\n</html>\n";
    }

    private static String formatSize(long bytes) {
        if (bytes <= 0) {
            return "0 B";
        }
        String[] units = {"B", "KB", "MB", "GB"};
        int i = (int) (Math.log(bytes) / Math.log(1024));
        if (i >= units.length) {
            i = units.length - 1;
        }
        double value = bytes / Math.pow(1024, i);
        return (i == 0 ? String.valueOf((long) value) : String.format("%.1f", value)) + " " + units[i];
    }

    private static final String STYLE = "<style>\n"
            + "  :root{--accent:#7c3aed;--bg:#f7f8fa;--surface:#fff;--border:#e2e5ea;"
            + "--text:#1a1d23;--muted:#5b6472;--danger:#b42318;--danger-bg:#fdeceb;"
            + "--success:#0f7d3d;--success-bg:#e7f5ec;}\n"
            + "  *{box-sizing:border-box;margin:0;padding:0;}\n"
            + "  body{font-family:-apple-system,BlinkMacSystemFont,'Segoe UI',Roboto,sans-serif;"
            + "background:var(--bg);color:var(--text);min-height:100vh;display:grid;place-items:center;padding:24px;}\n"
            + "  a{color:var(--accent);text-decoration:none;}a:hover{text-decoration:underline;}\n"
            + "  .card{background:var(--surface);border:1px solid var(--border);border-radius:8px;"
            + "width:100%;max-width:440px;overflow:hidden;box-shadow:0 1px 3px rgba(16,24,40,.08);}\n"
            + "  .brand{font-weight:650;padding:16px 24px;border-bottom:1px solid var(--border);}\n"
            + "  .body{padding:28px 24px;}\n"
            + "  .file-icon{font-size:32px;text-align:center;margin-bottom:12px;}\n"
            + "  h1{font-size:18px;text-align:center;word-break:break-all;}\n"
            + "  .sub{text-align:center;color:var(--muted);font-size:13px;margin-top:4px;}\n"
            + "  .field{margin-top:20px;}.field.hidden{display:none;}\n"
            + "  label{display:block;font-size:13px;color:var(--muted);margin-bottom:6px;}\n"
            + "  input{width:100%;padding:10px 12px;border:1px solid var(--border);border-radius:6px;font-size:14px;}\n"
            + "  button{width:100%;margin-top:20px;padding:11px 16px;border:none;border-radius:6px;"
            + "background:var(--accent);color:#fff;font-size:14px;font-weight:550;cursor:pointer;}\n"
            + "  button:disabled{opacity:.5;cursor:not-allowed;}\n"
            + "  .msg{display:none;margin-top:16px;padding:10px 13px;border-radius:6px;font-size:13px;text-align:center;}\n"
            + "  .msg.error{display:block;background:var(--danger-bg);color:var(--danger);}\n"
            + "  .msg.success{display:block;background:var(--success-bg);color:var(--success);}\n"
            + "  .state{text-align:center;color:var(--muted);padding:20px 0;}\n"
            + "  .foot{text-align:center;font-size:12px;color:var(--muted);margin-top:22px;}\n"
            + "</style>\n";
}
