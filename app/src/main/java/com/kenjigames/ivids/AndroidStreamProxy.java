package com.kenjigames.ivids;

import android.net.Uri;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import androidx.annotation.Nullable;
import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.PushbackInputStream;
import java.net.ConnectException;
import java.net.InetAddress;
import java.net.Proxy;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HashMap;
import java.util.Collections;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.zip.GZIPInputStream;
import okhttp3.Call;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;

/**
 * Native Android stream proxy handling /proxy?url=... requests with SSRF protection, caller validation,
 * HTTP Range/206 forwarding for MP4 seeking, dead-host caching, and same-origin M3U8 rewriting.
 */
public final class AndroidStreamProxy {

    private static final String CHROME_UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36";
    private static final String VLC_UA = "VLC/3.0.20 LibVLC/3.0.20";
    private static final long DEAD_HOST_TTL_MS = 300_000L;
    private static final int MAX_HOST_CACHE_ENTRIES = 256;
    private static final int MAX_MANIFEST_BYTES = 16 * 1024 * 1024;

    private static final ConcurrentHashMap<String, Long> DEAD_HOST_CACHE = new ConcurrentHashMap<>();
    private static volatile String sessionCapability;
    private static final Set<String> ALLOWED_LAN_HOSTS = Collections.newSetFromMap(new ConcurrentHashMap<String, Boolean>());
    private static final Map<String, Set<Call>> ACTIVE_SESSIONS = new HashMap<>();
    private static final LinkedHashMap<String, Boolean> CANCELLED_SESSIONS = new LinkedHashMap<>();
    private static final OkHttpClient HTTP_CLIENT = new OkHttpClient.Builder()
            .dns(AndroidStreamProxy::resolveVettedAddresses)
            .proxy(Proxy.NO_PROXY)
            .followRedirects(false)
            .followSslRedirects(false)
            .connectTimeout(3, TimeUnit.SECONDS)
            .readTimeout(5, TimeUnit.SECONDS)
            .build();

    private AndroidStreamProxy() {}

    /** Restricts proxy access to the active WebView's local media capability. */
    public static synchronized void setSessionCapability(String capability) {
        for (Set<Call> calls : ACTIVE_SESSIONS.values()) for (Call call : calls) call.cancel();
        ACTIVE_SESSIONS.clear();
        CANCELLED_SESSIONS.clear();
        HTTP_CLIENT.connectionPool().evictAll();
        sessionCapability = capability;
        ALLOWED_LAN_HOSTS.clear();
    }

    /** Cancels all outstanding segment, manifest and startup calls belonging to an abandoned stream. */
    public static synchronized void cancelStreamSession(String streamSession) {
        if (streamSession == null || !streamSession.matches("[a-zA-Z0-9._-]{1,100}")) return;
        CANCELLED_SESSIONS.put(streamSession, true);
        while (CANCELLED_SESSIONS.size() > 128) CANCELLED_SESSIONS.remove(CANCELLED_SESSIONS.keySet().iterator().next());
        Set<Call> calls = ACTIVE_SESSIONS.remove(streamSession);
        if (calls != null) for (Call call : calls) call.cancel();
    }

    /** Rejects a request for a cancelled generation, otherwise tracks it until its body closes. */
    private static synchronized void trackCall(String streamSession, Call call) throws IOException {
        if (streamSession == null) return;
        if (!streamSession.matches("[a-zA-Z0-9._-]{1,100}") || CANCELLED_SESSIONS.containsKey(streamSession)) throw new IOException("Cancelled stream session");
        Set<Call> calls = ACTIVE_SESSIONS.get(streamSession);
        if (calls == null) { calls = new java.util.HashSet<>(); ACTIVE_SESSIONS.put(streamSession, calls); }
        calls.add(call);
    }

    /** Removes a completed or failed request from its active generation. */
    private static synchronized void untrackCall(String streamSession, Call call) {
        Set<Call> calls = ACTIVE_SESSIONS.get(streamSession);
        if (calls != null) {
            calls.remove(call);
            if (calls.isEmpty()) ACTIVE_SESSIONS.remove(streamSession);
        }
    }

    /** Keeps one validated HTTP response associated with the stream generation until it closes. */
    private static final class UpstreamResponse {
        final Call call;
        final Response response;
        final String streamSession;

        UpstreamResponse(Call call, Response response, String streamSession) {
            this.call = call;
            this.response = response;
            this.streamSession = streamSession;
        }

        int getResponseCode() { return response.code(); }
        String getHeaderField(String name) { return response.header(name); }
        String getContentType() { return response.header("Content-Type"); }
        String getContentEncoding() { return response.header("Content-Encoding"); }
        InputStream getInputStream() throws IOException {
            if (response.body() == null) throw new IOException("Missing upstream body");
            return response.body().byteStream();
        }
        void disconnect() {
            try { response.close(); } finally { untrackCall(streamSession, call); }
        }
    }

    /** Starts a tracked HTTP connection using only the verified addresses from the client's DNS resolver. */
    private static UpstreamResponse openUpstream(Request request, String streamSession, int remaining) throws IOException {
        OkHttpClient client = HTTP_CLIENT.newBuilder()
                .connectTimeout(Math.min(3000, remaining), TimeUnit.MILLISECONDS)
                .readTimeout(Math.min(4500, remaining), TimeUnit.MILLISECONDS)
                .build();
        Call call = client.newCall(request);
        trackCall(streamSession, call);
        try {
            return new UpstreamResponse(call, call.execute(), streamSession);
        } catch (IOException | RuntimeException error) {
            untrackCall(streamSession, call);
            throw error;
        }
    }

    /** Allows RFC1918 destinations only when their numeric host was explicitly configured as a provider. */
    public static void setLanProviderHosts(org.json.JSONArray hosts) {
        ALLOWED_LAN_HOSTS.clear();
        for (int i = 0; i < hosts.length() && i < 100; i++) {
            String host = hosts.optString(i, "");
            if (host.matches("(?:\\d{1,3}\\.){3}\\d{1,3}")) {
                try {
                    InetAddress address = InetAddress.getByName(host);
                    if (address.getAddress().length == 4 && address.isSiteLocalAddress()) ALLOWED_LAN_HOSTS.add(address.getHostAddress());
                } catch (Exception ignored) {}
            }
        }
        HTTP_CLIENT.connectionPool().evictAll();
    }

    /**
     * Checks whether a WebResourceRequest targets the local /proxy endpoint on localhost, 127.0.0.1, or appassets host.
     *
     * @param url Intercepted request URI.
     * @return true if this is a local /proxy request.
     */
    public static boolean isProxyRequest(@Nullable Uri url) {
        if (url == null || !"/proxy".equals(url.getPath())) {
            return false;
        }
        String host = url.getHost();
        return "localhost".equalsIgnoreCase(host)
                || "127.0.0.1".equals(host)
                || LocalAssetHandler.APP_ASSET_HOST.equalsIgnoreCase(host);
    }

    /**
     * Builds app-origin-only CORS and Range-exposed headers for proxy responses.
     *
     * @return Mutable response header map.
     */
    public static Map<String, String> createCorsHeaders() {
        Map<String, String> corsHeaders = new HashMap<>();
        corsHeaders.put("Access-Control-Allow-Origin", "https://" + LocalAssetHandler.APP_ASSET_HOST);
        corsHeaders.put("Access-Control-Allow-Methods", "GET, HEAD, OPTIONS");
        corsHeaders.put("Access-Control-Allow-Headers", "Range, Content-Type");
        corsHeaders.put("X-Content-Type-Options", "nosniff");
        corsHeaders.put("Content-Security-Policy", "sandbox; default-src 'none'");
        corsHeaders.put("Access-Control-Expose-Headers", "Content-Length, Content-Range, Accept-Ranges, Retry-After");
        corsHeaders.put("Cache-Control", "no-store");
        return corsHeaders;
    }

    /**
     * Verifies that a /proxy request originates from the bundled application asset origin rather than third-party pages.
     *
     * @param request Intercepted WebResourceRequest targeting /proxy.
     * @param mainFrameUrl Tracked main-frame URL in the WebView.
     * @return true if main frame and caller headers match the trusted application origin.
     */
    public static boolean isLocalAppProxyCaller(WebResourceRequest request, @Nullable String mainFrameUrl) {
        if (request.isForMainFrame() || !LocalAssetHandler.isAppAssetUrl(mainFrameUrl)) {
            return false;
        }
        String supplied = request.getUrl().getQueryParameter("session");
        String expected = sessionCapability;
        if (supplied == null || expected == null || !MessageDigest.isEqual(expected.getBytes(StandardCharsets.UTF_8), supplied.getBytes(StandardCharsets.UTF_8))) return false;
        Map<String, String> reqHeaders = request.getRequestHeaders();
        if (reqHeaders == null) {
            return true;
        }
        boolean hasTrustedCallerHeader = false;
        String secFetchDest = "";
        for (Map.Entry<String, String> entry : reqHeaders.entrySet()) {
            if (entry.getKey() == null || entry.getValue() == null) continue;
            String keyLower = entry.getKey().toLowerCase(Locale.ROOT);
            String val = entry.getValue().trim();
            if (val.isEmpty()) continue;
            if ("referer".equals(keyLower)) {
                if (!LocalAssetHandler.isAppAssetUrl(val)) {
                    return false;
                }
                hasTrustedCallerHeader = true;
            }
            if ("sec-fetch-dest".equals(keyLower)) {
                secFetchDest = val.toLowerCase(Locale.ROOT);
                if ("document".equals(secFetchDest) || "iframe".equals(secFetchDest)) {
                    return false;
                }
            }
            if ("sec-fetch-site".equals(keyLower) && "cross-site".equalsIgnoreCase(val)) return false;
            if ("origin".equals(keyLower)) {
                if (("https://" + LocalAssetHandler.APP_ASSET_HOST).equalsIgnoreCase(val)) {
                    hasTrustedCallerHeader = true;
                } else if (!"null".equalsIgnoreCase(val) && !val.startsWith("file://")) {
                    return false;
                }
            }
        }
        return hasTrustedCallerHeader || "video".equals(secFetchDest) || "audio".equals(secFetchDest) || secFetchDest.isEmpty();
    }

    /**
     * Validates that a proxy target URL uses http/https and does not resolve to loopback, link-local,
     * CGNAT (100.64.0.0/10), unspecified, or multicast addresses while preserving LAN IPTV access.
     *
     * @param rawUrl Candidate upstream URL.
     * @return true if safe to connect, false otherwise.
     */
    public static boolean isSafeProxyUrl(@Nullable String rawUrl) {
        if (rawUrl == null || rawUrl.trim().isEmpty()) {
            return false;
        }
        try {
            URI uri = new URI(rawUrl.trim());
            if (uri.getUserInfo() != null) return false;
            String scheme = uri.getScheme();
            if (scheme == null || (!"http".equalsIgnoreCase(scheme) && !"https".equalsIgnoreCase(scheme))) {
                return false;
            }
            String host = uri.getHost();
            if (host == null || host.trim().isEmpty()) {
                return false;
            }
            String hostLower = host.trim().toLowerCase(Locale.ROOT);
            if (hostLower.startsWith("[") && hostLower.endsWith("]")) {
                hostLower = hostLower.substring(1, hostLower.length() - 1);
            }
            if ("localhost".equals(hostLower)
                    || hostLower.endsWith(".localhost")
                    || "0.0.0.0".equals(hostLower)
                    || "metadata".equals(hostLower)
                    || "metadata.google.internal".equals(hostLower)) {
                return false;
            }

            return !resolveVettedAddresses(hostLower).isEmpty();
        } catch (Exception e) {
            return false;
        }
    }

    /** Provides the actual HTTP client's DNS results after checking every resolved address. */
    private static List<InetAddress> resolveVettedAddresses(String hostname) throws UnknownHostException {
        String normalized = hostname.toLowerCase(Locale.ROOT);
        if (normalized.equals("localhost") || normalized.endsWith(".localhost") || normalized.equals("metadata") || normalized.equals("metadata.google.internal")) throw new UnknownHostException("Forbidden proxy hostname");
        InetAddress[] addresses = InetAddress.getAllByName(normalized);
        if (addresses.length == 0) throw new UnknownHostException("No upstream addresses");
        for (InetAddress address : addresses) {
            if (!isSafeIpAddress(address) || (address.isSiteLocalAddress() && (!normalized.equals(address.getHostAddress()) || !ALLOWED_LAN_HOSTS.contains(normalized)))) {
                throw new UnknownHostException("Forbidden upstream address");
            }
        }
        return Arrays.asList(addresses);
    }

    /**
     * Validates an individual IPv4 or IPv6 address against loopback, link-local, CGNAT,
     * IPv6 ULA/site-local, and IPv4-mapped IPv6 bypass patterns while keeping IPv4 LAN IPTV reachable.
     *
     * @param addr Resolved IP address.
     * @return true if safe to proxy, false otherwise.
     */
    static boolean isSafeIpAddress(InetAddress addr) {
        if (addr == null
                || addr.isAnyLocalAddress()
                || addr.isLoopbackAddress()
                || addr.isLinkLocalAddress()
                || addr.isMulticastAddress()) {
            return false;
        }
        byte[] rawBytes = addr.getAddress();
        if (rawBytes.length == 4) {
            return isSafeIpv4Bytes(rawBytes[0] & 0xFF, rawBytes[1] & 0xFF);
        }
        if (rawBytes.length == 16) {
            int b0 = rawBytes[0] & 0xFF;
            int b1 = rawBytes[1] & 0xFF;
            // Reject IPv6 ULA (fc00::/7) and deprecated site-local (fec0::/10)
            if ((b0 & 0xFE) == 0xFC || (b0 == 0xFE && (b1 & 0xC0) == 0xC0)) {
                return false;
            }
            boolean isIpv4Mapped = true;
            for (int i = 0; i < 10; i++) {
                if (rawBytes[i] != 0) {
                    isIpv4Mapped = false;
                    break;
                }
            }
            if (isIpv4Mapped && (rawBytes[10] & 0xFF) == 0xFF && (rawBytes[11] & 0xFF) == 0xFF) {
                return isSafeIpv4Bytes(rawBytes[12] & 0xFF, rawBytes[13] & 0xFF);
            }
        }
        return true;
    }

    /**
     * Checks IPv4 leading octets against loopback, unspecified, link-local, and CGNAT ranges.
     *
     * @param b0 First IPv4 octet (0..255).
     * @param b1 Second IPv4 octet (0..255).
     * @return true if allowed for upstream proxy connections.
     */
    private static boolean isSafeIpv4Bytes(int b0, int b1) {
        return b0 != 127 && b0 != 0 && !(b0 == 169 && b1 == 254) && !(b0 == 100 && b1 >= 64 && b1 <= 127);
    }

    /**
     * Checks whether a host recently failed with DNS/connect/timeout errors so WebView threads aren't stalled.
     *
     * @param hostLower - Normalized lowercase hostname.
     * @return true if still inside the 5-minute negative cache window.
     */
    private static boolean isDeadHost(@Nullable String hostLower) {
        if (hostLower == null || hostLower.isEmpty()) return false;
        Long expiresAt = DEAD_HOST_CACHE.get(hostLower);
        if (expiresAt == null) return false;
        if (System.currentTimeMillis() > expiresAt) {
            DEAD_HOST_CACHE.remove(hostLower, expiresAt);
            return false;
        }
        return true;
    }

    /**
     * Marks an unreachable hostname in the bounded negative host cache for 5 minutes.
     *
     * @param hostLower - Normalized lowercase hostname.
     */
    private static void markDeadHost(@Nullable String hostLower) {
        if (hostLower == null || hostLower.isEmpty()) return;
        if (DEAD_HOST_CACHE.size() >= MAX_HOST_CACHE_ENTRIES) {
            DEAD_HOST_CACHE.clear();
        }
        DEAD_HOST_CACHE.put(hostLower, System.currentTimeMillis() + DEAD_HOST_TTL_MS);
    }

    /**
     * Extracts a lowercase normalized hostname from a raw URL string for host caching.
     *
     * @param rawUrl - Candidate target URL.
     * @return Lowercase hostname or null if unparseable.
     */
    @Nullable
    private static String extractHostLower(@Nullable String rawUrl) {
        if (rawUrl == null || rawUrl.isEmpty()) return null;
        try {
            String host = new URI(rawUrl.trim()).getHost();
            return host != null ? host.trim().toLowerCase(Locale.ROOT) : null;
        } catch (Exception e) {
            return null;
        }
    }

    /**
     * Executes an intercepted /proxy request, forwarding Range headers and preserving 206 Partial Content
     * for video seeking while rewriting M3U8 manifest links to same-origin /proxy?url=.
     *
     * @param request Intercepted WebResourceRequest.
     * @return WebResourceResponse backed by upstream stream or rewritten M3U8 payload.
     */
    public static WebResourceResponse handleRequest(WebResourceRequest request) {
        Map<String, String> corsHeaders = createCorsHeaders();
        Uri proxyUri = request.getUrl();
        String targetUrl = proxyUri.getQueryParameter("url");
        if (targetUrl == null || targetUrl.isEmpty()) {
            return LocalAssetHandler.buildErrorResponse(400, "Bad Request", corsHeaders);
        }
        if (!isSafeProxyUrl(targetUrl)) {
            return LocalAssetHandler.buildErrorResponse(403, "Forbidden", corsHeaders);
        }
        String initialHostLower = extractHostLower(targetUrl);
        if (isDeadHost(initialHostLower)) {
            return LocalAssetHandler.buildErrorResponse(502, "Host Unreachable", corsHeaders);
        }

        String referer = proxyUri.getQueryParameter("referer");
        String origin = proxyUri.getQueryParameter("origin");
        String userAgent = proxyUri.getQueryParameter("user-agent");
        String streamSession = proxyUri.getQueryParameter("streamSession");
        boolean rawMode = "1".equals(proxyUri.getQueryParameter("raw"));
        String incomingRange = extractIncomingHeader(request, "Range");

        String lowerUrl = targetUrl.toLowerCase(Locale.ROOT);
        boolean isRawIptv = lowerUrl.matches("^https?://\\d+\\.\\d+\\.\\d+\\.\\d+.*")
                || lowerUrl.contains(":8008/")
                || lowerUrl.contains(":8080/")
                || lowerUrl.contains("/play/");

        String targetOrigin = extractOrigin(targetUrl);
        String firstUa = (userAgent != null && !userAgent.isEmpty()) ? userAgent : (isRawIptv ? VLC_UA : CHROME_UA);
        String[][] profiles = new String[][] {
            { firstUa, referer, origin },
            { VLC_UA, null, null },
            { CHROME_UA, targetOrigin != null ? targetOrigin + "/" : referer, targetOrigin != null ? targetOrigin : origin }
        };

        UpstreamResponse conn = null;
        String winningUa = firstUa;
        String winningRef = referer;
        String winningOrig = origin;
        int statusCode = 502;
        boolean blockedRedirectSsrf = false;
        boolean sawConnectionFailure = false;
        long startupDeadline = android.os.SystemClock.elapsedRealtime() + 12000L;

        for (String[] prof : profiles) {
            try {
                String currentUrl = targetUrl;
                boolean completedNonRedirect = false;
                for (int hop = 0; hop < 5; hop++) {
                    int remaining = (int) (startupDeadline - android.os.SystemClock.elapsedRealtime());
                    if (remaining <= 0) break;
                    if (!isSafeProxyUrl(currentUrl)) {
                        blockedRedirectSsrf = true;
                        break;
                    }
                    Request.Builder builder = new Request.Builder().url(currentUrl)
                            .header("User-Agent", prof[0]).header("Accept", "*/*").header("Accept-Encoding", "identity");
                    if (prof[1] != null && !prof[1].isEmpty()) builder.header("Referer", prof[1]);
                    if (prof[2] != null && !prof[2].isEmpty()) builder.header("Origin", prof[2]);
                    if (incomingRange != null && !incomingRange.isEmpty()) builder.header("Range", incomingRange);
                    conn = openUpstream(builder.build(), streamSession, remaining);

                    statusCode = conn.getResponseCode();
                    if (statusCode == 301 || statusCode == 302 || statusCode == 303 || statusCode == 307 || statusCode == 308) {
                        String location = conn.getHeaderField("Location");
                        conn.disconnect();
                        conn = null;
                        if (location == null || location.isEmpty()) break;
                        String nextUrl = new URI(currentUrl).resolve(location).toString();
                        if (!isSafeProxyUrl(nextUrl)) {
                            blockedRedirectSsrf = true;
                            break;
                        }
                        currentUrl = nextUrl;
                        continue;
                    }
                    completedNonRedirect = true;
                    break;
                }
                if (blockedRedirectSsrf) {
                    if (conn != null) { conn.disconnect(); conn = null; }
                    break;
                }
                if (!completedNonRedirect || conn == null) {
                    if (conn != null) { conn.disconnect(); conn = null; }
                    continue;
                }
                if (statusCode == 401 || statusCode == 403 || statusCode == 406) {
                    conn.disconnect();
                    conn = null;
                    continue;
                }
                targetUrl = currentUrl;
                lowerUrl = targetUrl.toLowerCase(Locale.ROOT);
                winningUa = prof[0];
                winningRef = prof[1];
                winningOrig = prof[2];
                sawConnectionFailure = false;
                break;
            } catch (UnknownHostException | ConnectException | SocketTimeoutException netEx) {
                sawConnectionFailure = true;
                if (conn != null) { conn.disconnect(); conn = null; }
                // Unreachable/timed-out host cannot be fixed by retrying alternate User-Agent profiles
                break;
            } catch (Exception e) {
                if (conn != null) { conn.disconnect(); conn = null; }
            }
        }

        if (blockedRedirectSsrf) {
            return LocalAssetHandler.buildErrorResponse(403, "Forbidden", corsHeaders);
        }
        if (conn == null || statusCode >= 400) {
            if (conn != null && statusCode == 429 && conn.getHeaderField("Retry-After") != null) corsHeaders.put("Retry-After", conn.getHeaderField("Retry-After"));
            if (conn != null) conn.disconnect();
            if (conn == null && sawConnectionFailure) {
                markDeadHost(initialHostLower);
            }
            return LocalAssetHandler.buildErrorResponse(statusCode >= 400 ? statusCode : 502, "Upstream Error", corsHeaders);
        }

        return buildProxyWebResponse(conn, targetUrl, lowerUrl, statusCode, winningUa, winningRef, winningOrig, rawMode, corsHeaders);
    }

    private static WebResourceResponse buildProxyWebResponse(
            UpstreamResponse conn,
            String targetUrl,
            String lowerUrl,
            int statusCode,
            String winningUa,
            String winningRef,
            String winningOrig,
            boolean rawMode,
            Map<String, String> corsHeaders) {
        try {
            String contentType = conn.getContentType();
            if (contentType == null || contentType.isEmpty()) {
                contentType = "application/octet-stream";
            }
            String contentEncoding = conn.getContentEncoding();
            boolean isGzipEncoded = (contentEncoding != null && contentEncoding.toLowerCase(Locale.ROOT).contains("gzip"))
                    || lowerUrl.endsWith(".gz");
            InputStream rawStream = isGzipEncoded ? new GZIPInputStream(conn.getInputStream()) : conn.getInputStream();

            boolean isM3u8 = false;
            if (!rawMode && statusCode != 206 && !isGzipEncoded && !contentType.toLowerCase(Locale.ROOT).startsWith("video/")) {
                PushbackInputStream peekStream = new PushbackInputStream(rawStream, 8192);
                byte[] peekBuf = new byte[4096];
                int peeked = peekStream.read(peekBuf);
                if (peeked > 0) {
                    peekStream.unread(peekBuf, 0, peeked);
                    String headText = new String(peekBuf, 0, peeked, StandardCharsets.UTF_8);
                    boolean hasHlsTags = headText.contains("#EXT-X-");
                    boolean isChannelPlaylist = headText.contains("#EXTM3U") && headText.contains("#EXTINF:") && !hasHlsTags;
                    isM3u8 = !isChannelPlaylist && (
                            lowerUrl.contains(".m3u8")
                            || contentType.toLowerCase(Locale.ROOT).contains("mpegurl")
                            || (headText.contains("#EXTM3U") && hasHlsTags)
                    );
                } else {
                    isM3u8 = lowerUrl.contains(".m3u8") || contentType.toLowerCase(Locale.ROOT).contains("mpegurl");
                }
                rawStream = peekStream;
            }

            if (isM3u8 && statusCode != 206) {
                byte[] bodyBytes = rewriteM3u8Manifest(conn, rawStream, targetUrl, winningRef, winningOrig, winningUa);
                conn.disconnect();
                return new WebResourceResponse("application/vnd.apple.mpegurl", "UTF-8", 200, "OK", corsHeaders, new ByteArrayInputStream(bodyBytes));
            }

            String cleanMime = isGzipEncoded && lowerUrl.endsWith(".xml.gz")
                    ? "application/xml"
                    : contentType.split(";")[0].trim();
            if (cleanMime.matches("(?i)text/html|application/xhtml\\+xml|application/javascript|text/javascript|image/svg\\+xml")) cleanMime = "text/plain";

            if (!isGzipEncoded) {
                String contentLength = conn.getHeaderField("Content-Length");
                if (contentLength != null && !contentLength.isEmpty()) {
                    corsHeaders.put("Content-Length", contentLength);
                }
            }
            String contentRange = conn.getHeaderField("Content-Range");
            if (contentRange != null && !contentRange.isEmpty()) {
                corsHeaders.put("Content-Range", contentRange);
            }
            String acceptRanges = conn.getHeaderField("Accept-Ranges");
            if ((acceptRanges != null && !acceptRanges.isEmpty()) || contentRange != null || cleanMime.startsWith("video/")) {
                corsHeaders.put("Accept-Ranges", (acceptRanges != null && !acceptRanges.isEmpty()) ? acceptRanges : "bytes");
            }

            String reason = statusCode == 206 ? "Partial Content" : "OK";
            final UpstreamResponse activeConn = conn;
            InputStream closingStream = new FilterInputStream(rawStream) {
                @Override
                public void close() throws IOException {
                    try {
                        super.close();
                    } finally {
                        activeConn.disconnect();
                    }
                }
            };
            return new WebResourceResponse(cleanMime, null, statusCode, reason, corsHeaders, closingStream);
        } catch (Exception e) {
            conn.disconnect();
            return LocalAssetHandler.buildErrorResponse(502, "Proxy Error", corsHeaders);
        }
    }

    private static byte[] rewriteM3u8Manifest(
            UpstreamResponse conn,
            InputStream rawStream,
            String targetUrl,
            String winningRef,
            String winningOrig,
            String winningUa) throws Exception {
        StringBuilder sb = new StringBuilder();
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(rawStream, StandardCharsets.UTF_8))) {
            StringBuilder extra = new StringBuilder();
            if (sessionCapability != null) extra.append("&session=").append(URLEncoder.encode(sessionCapability, "UTF-8"));
            if (conn.streamSession != null) extra.append("&streamSession=").append(URLEncoder.encode(conn.streamSession, "UTF-8"));
            if (winningRef != null && !winningRef.isEmpty()) extra.append("&referer=").append(URLEncoder.encode(winningRef, "UTF-8"));
            if (winningOrig != null && !winningOrig.isEmpty()) extra.append("&origin=").append(URLEncoder.encode(winningOrig, "UTF-8"));
            if (winningUa != null && !winningUa.isEmpty()) extra.append("&user-agent=").append(URLEncoder.encode(winningUa, "UTF-8"));
            String suffix = extra.toString();
            URI baseUri = new URI(targetUrl);

            String line;
            int totalBytes = 0;
            while ((line = reader.readLine()) != null) {
                totalBytes += line.length() + 1;
                if (totalBytes > MAX_MANIFEST_BYTES) {
                    throw new IOException("M3U8 manifest exceeds maximum allowed size");
                }
                String trimmed = line.trim();
                if (trimmed.isEmpty()) continue;
                if (trimmed.startsWith("#")) {
                    if (trimmed.contains("URI=\"")) {
                        int uStart = trimmed.indexOf("URI=\"") + 5;
                        int uEnd = trimmed.indexOf("\"", uStart);
                        if (uEnd > uStart) {
                            String rawUri = trimmed.substring(uStart, uEnd);
                            String resolvedUri = (rawUri.startsWith("http://") || rawUri.startsWith("https://"))
                                    ? rawUri
                                    : baseUri.resolve(rawUri).toString();
                            if (resolvedUri.startsWith("http://") || resolvedUri.startsWith("https://")) {
                                String proxiedUri = "/proxy?url=" + URLEncoder.encode(resolvedUri, "UTF-8") + suffix;
                                trimmed = trimmed.substring(0, uStart) + proxiedUri + trimmed.substring(uEnd);
                            }
                        }
                    }
                    sb.append(trimmed).append("\n");
                } else {
                    String resolved = (trimmed.startsWith("http://") || trimmed.startsWith("https://"))
                            ? trimmed
                            : baseUri.resolve(trimmed).toString();
                    if (resolved.startsWith("http://") || resolved.startsWith("https://")) {
                        sb.append("/proxy?url=")
                          .append(URLEncoder.encode(resolved, "UTF-8"))
                          .append(suffix)
                          .append("\n");
                    }
                }
            }
        } finally {
            conn.disconnect();
        }
        return sb.toString().getBytes(StandardCharsets.UTF_8);
    }

    @Nullable
    private static String extractIncomingHeader(WebResourceRequest request, String headerName) {
        Map<String, String> headers = request.getRequestHeaders();
        if (headers == null) return null;
        for (Map.Entry<String, String> entry : headers.entrySet()) {
            if (entry.getKey() != null && headerName.equalsIgnoreCase(entry.getKey())) {
                return entry.getValue();
            }
        }
        return null;
    }

    @Nullable
    private static String extractOrigin(String rawUrl) {
        try {
            URI parsed = new URI(rawUrl);
            if (parsed.getScheme() != null && parsed.getAuthority() != null) {
                return parsed.getScheme() + "://" + parsed.getAuthority();
            }
        } catch (Exception ignored) {}
        return null;
    }
}
