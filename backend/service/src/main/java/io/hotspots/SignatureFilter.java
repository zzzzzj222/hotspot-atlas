package io.hotspots;

import jakarta.servlet.*;
import jakarta.servlet.http.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Clock;
import java.util.HexFormat;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/** One deployment trusts one project. Host authentication precedes any tenant lookup. */
@Component
final class SignatureFilter extends OncePerRequestFilter {
    record Actor(String tenant, String user) {}
    private final String project;
    private final SecretKeySpec key;
    private final JdbcTemplate db;
    private final Clock clock;

    SignatureFilter(@Value("${HOTSPOTS_PROJECT}") String project, @Value("${HOTSPOTS_SECRET:}") String secret,
                    JdbcTemplate db, Clock clock) {
        if (secret.isBlank() || secret.getBytes(StandardCharsets.UTF_8).length < 32 || !project.matches("[A-Za-z0-9_-]{1,64}"))
            throw new IllegalStateException("Set HOTSPOTS_SECRET (32+ bytes) and a valid HOTSPOTS_PROJECT");
        this.project = project;
        this.key = new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256");
        this.db = db;
        this.clock = clock;
    }

    @Override protected void doFilterInternal(HttpServletRequest req, HttpServletResponse res, FilterChain chain)
            throws IOException, ServletException {
        if ("GET".equals(req.getMethod()) && "/health".equals(req.getRequestURI())) {
            chain.doFilter(req, res);
            return;
        }
        byte[] body = req.getInputStream().readNBytes(8193);
        if (body.length > 8192) { res.setStatus(413); return; }
        String tenant = req.getHeader("X-Hot-Tenant"), user = req.getHeader("X-Hot-User");
        res.setHeader("Cache-Control", "no-store");
        if (!valid(req, tenant, user, body)) {
            res.setStatus(401);
            res.setContentType("application/json;charset=UTF-8");
            res.getWriter().write("{\"message\":\"请求签名无效或已过期\"}");
            return;
        }
        req.setAttribute("actor", new Actor(tenant, user));
        chain.doFilter(new HttpServletRequestWrapper(req) {
            @Override public ServletInputStream getInputStream() {
                var stream = new ByteArrayInputStream(body);
                return new ServletInputStream() {
                    public int read() { return stream.read(); }
                    public int read(byte[] b, int off, int len) { return stream.read(b,off,len); }
                    public boolean isFinished() { return stream.available() == 0; }
                    public boolean isReady() { return true; }
                    public void setReadListener(ReadListener listener) { throw new UnsupportedOperationException(); }
                };
            }
        }, res);
    }

    private boolean valid(HttpServletRequest req, String tenant, String user, byte[] body) {
        String time = req.getHeader("X-Hot-Time"), nonce = req.getHeader("X-Hot-Nonce");
        String signature = req.getHeader("X-Hot-Signature");
        if (!project.equals(req.getHeader("X-Hot-Project")) ||
            tenant == null || !tenant.matches("[a-z0-9][a-z0-9_-]{0,47}") ||
            user == null || !user.matches("[a-z0-9][a-z0-9_-]{0,63}") ||
            nonce == null || !nonce.matches("[a-f0-9-]{32,36}") ||
            signature == null || !signature.matches("[a-f0-9]{64}") ||
            time == null || !time.matches("[0-9]{10}") ||
            Math.abs(clock.instant().getEpochSecond() - Long.parseLong(time)) > 90) return false;
        String target = req.getRequestURI() + (req.getQueryString()==null ? "" : "?" + req.getQueryString());
        String prefix = String.join("\n", req.getMethod(), target, project, tenant, user, time, nonce) + "\n";
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(key);
            mac.update(prefix.getBytes(StandardCharsets.UTF_8));
            if (!MessageDigest.isEqual(mac.doFinal(body), HexFormat.of().parseHex(signature))) return false;
            db.update("insert into hot_nonce(nonce_id,expires_at) values(?,?)",nonce,clock.millis()+181000);
            return true;
        } catch (DuplicateKeyException replay) { return false; }
        catch (java.security.GeneralSecurityException ex) { throw new IllegalStateException(ex); }
    }
}
