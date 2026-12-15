package com.blockandsole.shared.storage;

import com.blockandsole.shared.error.ApiException;
import com.blockandsole.shared.error.ErrorCode;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.util.HexFormat;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.MediaType;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

/**
 * Cloudinary storage through its signed REST upload API (no SDK). Configured only by the
 * {@code CLOUDINARY_URL} environment variable ({@code cloudinary://<key>:<secret>@<cloud>}).
 * Resized copies come from URL transformations: {@code f_auto} serves WebP or AVIF where supported.
 *
 * <p><b>Not yet verified against a live account</b>: the tests cover signing and URLs only.
 */
public class CloudinaryStorageService implements StorageService {

    private static final Logger log = LoggerFactory.getLogger(CloudinaryStorageService.class);

    private final String cloudName;
    private final String apiKey;
    private final String apiSecret;
    private final RestClient http;
    private final Clock clock;

    public CloudinaryStorageService(String cloudinaryUrl, RestClient.Builder builder, Clock clock) {
        URI uri = URI.create(cloudinaryUrl);
        String userInfo = uri.getRawUserInfo();
        if (!"cloudinary".equals(uri.getScheme()) || userInfo == null || !userInfo.contains(":") || uri.getHost() == null) {
            throw new IllegalStateException("CLOUDINARY_URL must look like cloudinary://<api_key>:<api_secret>@<cloud_name>");
        }
        this.apiKey = userInfo.substring(0, userInfo.indexOf(':'));
        this.apiSecret = userInfo.substring(userInfo.indexOf(':') + 1);
        this.cloudName = uri.getHost();
        this.http = builder.baseUrl("https://api.cloudinary.com/v1_1/" + cloudName).build();
        this.clock = clock;
    }

    @Override
    public StorageProvider provider() {
        return StorageProvider.CLOUDINARY;
    }

    @Override
    public StoredFile store(String key, byte[] bytes, ImageFormat format) {
        Map<String, String> params = new TreeMap<>();
        params.put("public_id", publicId(key));
        params.put("overwrite", "false");
        params.put("timestamp", String.valueOf(clock.instant().getEpochSecond()));

        MultiValueMap<String, Object> form = new LinkedMultiValueMap<>();
        params.forEach(form::add);
        form.add("api_key", apiKey);
        form.add("signature", sign(params, apiSecret));
        form.add("file", new ByteArrayResource(bytes) {
            @Override
            public String getFilename() {
                return "upload." + format.extension();
            }
        });
        try {
            http.post().uri("/image/upload").contentType(MediaType.MULTIPART_FORM_DATA).body(form).retrieve().toBodilessEntity();
        } catch (RestClientException e) {
            log.error("Cloudinary upload failed for {}", key, e);
            throw new ApiException(ErrorCode.STORAGE_UNAVAILABLE, "Image storage is unavailable. Try again shortly.");
        }
        return new StoredFile(StorageProvider.CLOUDINARY, key, url(key));
    }

    @Override
    public byte[] read(String key) {
        return RestClient.create().get().uri(url(key)).retrieve().body(byte[].class);
    }

    @Override
    public void delete(String key) {
        Map<String, String> params = new TreeMap<>();
        params.put("public_id", publicId(key));
        params.put("timestamp", String.valueOf(clock.instant().getEpochSecond()));
        MultiValueMap<String, Object> form = new LinkedMultiValueMap<>();
        params.forEach(form::add);
        form.add("api_key", apiKey);
        form.add("signature", sign(params, apiSecret));
        try {
            http.post().uri("/image/destroy").contentType(MediaType.MULTIPART_FORM_DATA).body(form).retrieve().toBodilessEntity();
        } catch (RestClientException e) {
            log.warn("Cloudinary delete failed for {}", key, e);
        }
    }

    @Override
    public String url(String key) {
        return "https://res.cloudinary.com/" + cloudName + "/image/upload/f_auto,q_auto/" + publicId(key);
    }

    @Override
    public String url(String key, int width) {
        return "https://res.cloudinary.com/" + cloudName + "/image/upload/f_auto,q_auto,c_limit,w_" + width + "/" + publicId(key);
    }

    /** Cloudinary public IDs have no extension. */
    static String publicId(String key) {
        return key.substring(0, key.lastIndexOf('.'));
    }

    /** SHA-1 of the sorted {@code k=v} pairs joined by {@code &}, followed by the API secret. */
    static String sign(Map<String, String> params, String secret) {
        String toSign = new TreeMap<>(params).entrySet().stream()
                .map(e -> e.getKey() + "=" + e.getValue())
                .collect(Collectors.joining("&")) + secret;
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-1").digest(toSign.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
