package ao.co.ensa.investor.service;

import ao.co.ensa.investor.model.entity.ContentBlock;
import ao.co.ensa.investor.repository.ContentBlockRepository;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestTemplate;

import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManager;
import javax.net.ssl.X509TrustManager;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.security.KeyManagementException;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.security.cert.X509Certificate;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

@Service
@Slf4j
public class MarketService {

    private static final String BODIVA_URL =
            "https://www.bodiva.ao/website/api/GetAllDaillyTradeAmountVariation_no.php?securityCode=ENSAAAAA&timeline=0";

    private final RestTemplate restTemplate;
    private final HttpClient liveHttp;             // BNA + Yahoo: plain client (Spring's request wrapper gets BNA's error page)
    private final ContentBlockRepository contentBlockRepository;
    private final ObjectMapper mapper = new ObjectMapper();

    public MarketService(ContentBlockRepository contentBlockRepository) {
        this.restTemplate = createInsecureRestTemplate();
        this.contentBlockRepository = contentBlockRepository;
        // HTTP/1.1: BNA's gateway resets HTTP/2 streams from the Java client
        this.liveHttp = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).connectTimeout(Duration.ofSeconds(6)).build();
    }

    private RestTemplate createInsecureRestTemplate() {
        try {
            TrustManager[] trustAllCerts = new TrustManager[]{
                new X509TrustManager() {
                    public X509Certificate[] getAcceptedIssuers() { return null; }
                    public void checkClientTrusted(X509Certificate[] certs, String authType) { }
                    public void checkServerTrusted(X509Certificate[] certs, String authType) { }
                }
            };

            SSLContext sslContext = SSLContext.getInstance("TLS");
            sslContext.init(null, trustAllCerts, new SecureRandom());

            HttpClient httpClient = HttpClient.newBuilder()
                    .sslContext(sslContext)
                    .connectTimeout(Duration.ofSeconds(15))
                    .build();

            JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(httpClient);
            factory.setReadTimeout(Duration.ofSeconds(20));
            return new RestTemplate(factory);
        } catch (NoSuchAlgorithmException | KeyManagementException e) {
            log.error("Failed to create insecure RestTemplate, falling back to default", e);
            return new RestTemplate();
        }
    }

    /**
     * Fetches ENSA daily trade data from BODIVA.
     * Result is cached in Redis for 10 minutes under the "bodivaMarket" cache.
     */
    @Cacheable(value = "bodivaMarket", key = "'ensa-trades'")
    public Object fetchBodivaTradeData() {
        log.info("Fetching fresh BODIVA trade data from upstream API");
        return restTemplate.getForObject(BODIVA_URL, Object.class);
    }

    // ---- Live indicators for the site's indicators bar ----

    private static final String BNA_RATE_URL =
            "https://www.bna.ao/service/rest/taxas/get/taxa/referencia?moeda=%s&tipocambio=b";
    private static final String BNA_SEARCH_URL = "https://www.bna.ao/service/rest/generic/sharepoint/v2/search";
    private static final String BODIVA_SUMMARY_URL = "https://www.bodiva.ao/website/api/GetAllMarketSummary_no.php";
    private static final String YAHOO_BRENT_URL = "https://query1.finance.yahoo.com/v8/finance/chart/BZ=F?range=5d&interval=1d";
    private static final String BROWSER_UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120 Safari/537.36";
    private static final String RATES_BLOCK_KEY = "live_market_rates";

    /**
     * Real values for the indicators bar, all fetched here (the site only calls this API):
     * USD/AOA and EUR/AOA (BNA reference rate, selling), Taxa BNA (BNA), Acções ENSA and the day's traded
     * volume (BODIVA market summary) and Brent (ICE future, Yahoo Finance). The last good value of each is kept in
     * content_blocks ({@value #RATES_BLOCK_KEY}): when a source is down its last real value is shown with its
     * date — never a value from another provider or a typed one. Cached 10 min with the BODIVA data.
     */
    @Cacheable(value = "bodivaMarket", key = "'live-indicators'")
    public Map<String, Object> fetchLiveIndicators() {
        Map<String, Object> history = readRateHistory();
        boolean changed = false;
        List<Map<String, Object>> items = new ArrayList<>();

        // BNA reference rates; the daily change needs the previous BNA day, kept in history
        for (String code : List.of("USD", "EUR")) {
            Map<String, Object> rate = fetchBnaRate(code);
            if (rate != null) changed |= recordBnaRate(history, code, rate);
            Map<String, Object> h = asMap(history.get(code));
            if (h != null && h.get("rate") instanceof Number r) {
                items.add(item(code.toLowerCase(Locale.ROOT) + "_aoa", code + "/AOA", r.doubleValue(), "AOA",
                        h.get("date"), pctChange(r.doubleValue(), h.get("prevRate")), "%"));
            }
        }

        // BNA policy rate; a new value from BNA comes with a new date, so the same history logic applies
        Map<String, Object> taxa = fetchBnaPolicyRate();
        if (taxa != null) changed |= recordBnaRate(history, "TAXA_BNA", taxa);
        Map<String, Object> th = asMap(history.get("TAXA_BNA"));
        if (th != null && th.get("rate") instanceof Number r) {
            Double pp = th.get("prevRate") instanceof Number p ? round(r.doubleValue() - p.doubleValue(), 2) : null;
            items.add(item("taxa_bna", "Taxa BNA", r.doubleValue(), "%", th.get("date"), pp, "p.p."));
        }

        // BODIVA: ENSA quote and the day's traded volume
        List<Map<?, ?>> summary = fetchBodivaSummary();
        if (summary != null && !summary.isEmpty()) {
            String day = summary.stream().map(m -> String.valueOf(m.get("TRANS_DATE"))).max(String::compareTo).orElse(null);
            double volume = 0;
            for (Map<?, ?> m : summary) {
                if (day != null && day.equals(String.valueOf(m.get("TRANS_DATE")))) volume += num(m.get("TURNOVER_VALUE"));
                if ("ENSAAAAA".equals(m.get("SYMBOL"))) {
                    changed |= remember(history, "ENSA", item("ensa", "Acções ENSA", num(m.get("CLOSE_PRICE")), "Kz",
                            m.get("TRANS_DATE"), round(num(m.get("CHANGE_PRICE")), 2), "%"));
                }
            }
            if (volume > 0) {
                changed |= remember(history, "BODIVA_VOLUME",
                        item("bodiva_volume", "BODIVA – volume do dia", Math.round(volume), "Kz-volume", day, null, null));
            }
        }
        addRemembered(items, history, "ENSA");
        addRemembered(items, history, "BODIVA_VOLUME");

        // Brent (front-month future, quoted during the trading day)
        Map<String, Object> brent = fetchBrent();
        if (brent != null) changed |= remember(history, "BRENT", brent);
        addRemembered(items, history, "BRENT");

        if (changed) writeRateHistory(history);

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("items", items);
        result.put("fetchedAt", OffsetDateTime.now(ZoneOffset.UTC).toString());
        return result;
    }

    /** Latest BNA reference rate for a currency: {rate, date}, or null when BNA is unavailable. */
    private Map<String, Object> fetchBnaRate(String code) {
        for (int attempt = 1; attempt <= 2; attempt++) {      // BNA's gateway answers 502 now and then
            try {
                // BNA answers JSON labelled text/html, so read text and parse it here
                String raw = send(String.format(BNA_RATE_URL, code.toLowerCase(Locale.ROOT)), null, "https://www.bna.ao/");
                Map<?, ?> body = mapper.readValue(raw, Map.class);
                if (!Boolean.TRUE.equals(body.get("success"))) return null;
                Map<?, ?> r = (Map<?, ?>) ((List<?>) body.get("genericResponse")).get(0);
                if (!(r.get("taxa") instanceof Number taxa) || r.get("data") == null) return null;
                return rateOf(taxa.doubleValue(), String.valueOf(r.get("data")));
            } catch (Exception e) {
                log.warn("BNA rate for {} unavailable (attempt {}): {}", code, attempt, e.getMessage());
            }
        }
        return null;
    }

    /** BNA policy rate ("Taxa BNA", e.g. "14,75%") from the list the BNA website shows: {rate, date}. */
    private Map<String, Object> fetchBnaPolicyRate() {
        String payload = "{\"url\":\"Taxa BNA\",\"parameters\":{\"$filter\":\"Idioma eq 'Português'\"}}";
        for (int attempt = 1; attempt <= 2; attempt++) {
            try {
                String raw = send(BNA_SEARCH_URL, payload, "https://www.bna.ao/");
                List<?> list = mapper.readValue(raw, List.class);
                for (Object o : list) {
                    Map<?, ?> m = (Map<?, ?>) o;
                    if (!"Taxa BNA".equals(String.valueOf(m.get("Title")).trim())) continue;
                    double rate = Double.parseDouble(String.valueOf(m.get("Taxa")).replace("%", "").replace(",", ".").trim());
                    String modified = String.valueOf(m.get("Modified"));
                    return rateOf(rate, modified.length() >= 10 ? modified.substring(0, 10) : modified);
                }
                return null;
            } catch (Exception e) {
                log.warn("BNA policy rate unavailable (attempt {}): {}", attempt, e.getMessage());
            }
        }
        return null;
    }

    /** BODIVA public market summary: one row per security traded on the last session. */
    private List<Map<?, ?>> fetchBodivaSummary() {
        try {
            // BODIVA refuses non-browser user agents (403); its certificate needs the lenient client
            String raw = restTemplate.exchange(BODIVA_SUMMARY_URL, HttpMethod.GET,
                    new HttpEntity<>(browserHeaders("https://www.bodiva.ao/")), String.class).getBody();
            List<Map<?, ?>> rows = new ArrayList<>();
            for (Object o : mapper.readValue(raw, List.class)) rows.add((Map<?, ?>) o);
            return rows;
        } catch (Exception e) {
            log.warn("BODIVA market summary unavailable: {}", e.getMessage());
            return null;
        }
    }

    /** Brent (ICE front-month future BZ=F via Yahoo Finance, USD/barrel): last price and change vs the previous settlement. */
    private Map<String, Object> fetchBrent() {
        try {
            // FRED is unreachable from the app server's network; Yahoo's chart API answers without a key
            Map<?, ?> chart = mapper.readValue(send(YAHOO_BRENT_URL, null, "https://finance.yahoo.com/"), Map.class);
            Map<?, ?> result = (Map<?, ?>) ((List<?>) ((Map<?, ?>) chart.get("chart")).get("result")).get(0);
            Map<?, ?> meta = (Map<?, ?>) result.get("meta");
            if (!(meta.get("regularMarketPrice") instanceof Number price) || !(meta.get("regularMarketTime") instanceof Number time)) return null;
            Double change = meta.get("regularMarketChangePercent") instanceof Number c ? round(c.doubleValue(), 2) : null;
            if (change == null) {
                // daily closes have gaps (null): compare with the last close before the current one
                List<?> closes = (List<?>) ((Map<?, ?>) ((List<?>) ((Map<?, ?>) result.get("indicators")).get("quote")).get(0)).get("close");
                List<Double> real = closes.stream().filter(Number.class::isInstance).map(n -> ((Number) n).doubleValue()).toList();
                if (real.size() > 1) change = pctChange(price.doubleValue(), real.get(real.size() - 2));
            }
            String date = Instant.ofEpochSecond(time.longValue()).atZone(ZoneOffset.UTC).toLocalDate().toString();
            return item("brent", "Petróleo Brent", round(price.doubleValue(), 2), "USD", date, change, "%");
        } catch (Exception e) {
            log.warn("Brent (Yahoo) unavailable: {}", e.getMessage());
            return null;
        }
    }

    /** GET (body == null) or JSON POST with browser-like headers; throws on HTTP errors. */
    private String send(String url, String jsonBody, String referer) throws Exception {
        HttpRequest.Builder b = HttpRequest.newBuilder(URI.create(url))
                .timeout(Duration.ofSeconds(15))
                .header("User-Agent", BROWSER_UA)
                .header("Accept", "application/json, text/plain, */*")
                .header("Referer", referer);
        if (jsonBody == null) {
            b.GET();
        } else {
            b.header("Content-Type", "application/json").header("Origin", referer.replaceAll("/$", ""))
             .POST(HttpRequest.BodyPublishers.ofString(jsonBody));
        }
        HttpResponse<String> r = liveHttp.send(b.build(), HttpResponse.BodyHandlers.ofString());
        if (r.statusCode() >= 400) throw new IllegalStateException("HTTP " + r.statusCode());
        return r.body();
    }

    private static HttpHeaders browserHeaders(String referer) {
        HttpHeaders h = new HttpHeaders();
        h.set(HttpHeaders.USER_AGENT, BROWSER_UA);
        h.set(HttpHeaders.ACCEPT, "application/json, text/plain, */*");
        h.set(HttpHeaders.REFERER, referer);
        return h;
    }

    private static Map<String, Object> item(String key, String label, double value, String unit, Object date,
                                            Double change, String changeUnit) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("key", key);
        m.put("label", label);
        m.put("value", value);
        m.put("unit", unit);
        m.put("date", date == null ? null : String.valueOf(date));
        m.put("change", change);
        m.put("changeUnit", changeUnit);
        return m;
    }

    private static Map<String, Object> rateOf(double rate, String date) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("rate", rate);
        m.put("date", date);
        return m;
    }

    /** Stores the latest good item under a key. Returns true when it differs from the stored one. */
    private static boolean remember(Map<String, Object> history, String key, Map<String, Object> item) {
        if (item.equals(history.get(key))) return false;
        history.put(key, item);
        return true;
    }

    private static void addRemembered(List<Map<String, Object>> items, Map<String, Object> history, String key) {
        Map<String, Object> m = asMap(history.get(key));
        if (m != null) items.add(m);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> asMap(Object o) {
        return o instanceof Map ? (Map<String, Object>) o : null;
    }

    private static Double pctChange(double value, Object previous) {
        return previous instanceof Number p && p.doubleValue() > 0 ? round((value - p.doubleValue()) / p.doubleValue() * 100, 4) : null;
    }

    private static double num(Object o) {
        try {
            return o == null ? 0 : Double.parseDouble(String.valueOf(o));
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    private static double round(double v, int decimals) {
        double f = Math.pow(10, decimals);
        return Math.round(v * f) / f;
    }

    /** Remembers the latest and the previous BNA day per series. Returns true when something changed. */
    private boolean recordBnaRate(Map<String, Object> history, String code, Map<String, Object> rate) {
        @SuppressWarnings("unchecked")
        Map<String, Object> h = (Map<String, Object>) history.computeIfAbsent(code, k -> new LinkedHashMap<String, Object>());
        String date = (String) rate.get("date");
        Object value = rate.get("rate");
        if (h.get("date") == null) {
            h.put("date", date);
            h.put("rate", value);
            return true;
        }
        int cmp = date.compareTo(String.valueOf(h.get("date")));
        if (cmp > 0) {                       // a new BNA day: the stored one becomes "previous"
            h.put("prevDate", h.get("date"));
            h.put("prevRate", h.get("rate"));
            h.put("date", date);
            h.put("rate", value);
            return true;
        }
        if (cmp == 0 && !value.equals(h.get("rate"))) {   // same day, corrected by BNA
            h.put("rate", value);
            return true;
        }
        return false;
    }

    private Map<String, Object> readRateHistory() {
        try {
            return contentBlockRepository.findByBlockKey(RATES_BLOCK_KEY)
                    .map(b -> {
                        try {
                            return mapper.readValue(b.getData(), new TypeReference<LinkedHashMap<String, Object>>() {});
                        } catch (Exception e) {
                            return new LinkedHashMap<String, Object>();
                        }
                    })
                    .orElseGet(LinkedHashMap::new);
        } catch (Exception e) {
            log.warn("Could not read stored exchange-rate history: {}", e.getMessage());
            return new LinkedHashMap<>();
        }
    }

    private void writeRateHistory(Map<String, Object> history) {
        try {
            ContentBlock block = contentBlockRepository.findByBlockKey(RATES_BLOCK_KEY).orElseGet(ContentBlock::new);
            block.setBlockKey(RATES_BLOCK_KEY);
            block.setData(mapper.writeValueAsString(history));
            block.setUpdatedAt(LocalDateTime.now());
            contentBlockRepository.save(block);
        } catch (Exception e) {
            log.warn("Could not store exchange-rate history: {}", e.getMessage());
        }
    }
}
