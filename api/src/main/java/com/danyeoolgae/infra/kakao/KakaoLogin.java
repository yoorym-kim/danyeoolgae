package com.danyeoolgae.infra.kakao;

import com.danyeoolgae.global.exception.ApiException;
import com.fasterxml.jackson.databind.JsonNode;
import java.time.Duration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

/**
 * M002 카카오가 화면에 준 인가 코드를 회원번호와 이메일로 바꾼다. 화면이 보낸 액세스 토큰을 받으면 다른 앱에서 발급한 토큰으로도
 * 로그인할 수 있으므로, 우리 앱의 비밀 키로 서버가 직접 교환한다. 회원번호와 이메일만 쓴다.
 */
@Component
public class KakaoLogin {
    private static final Logger log = LoggerFactory.getLogger(KakaoLogin.class);

    private final String clientId, clientSecret, redirectUri, authUrl, apiUrl;
    private final RestClient http;

    public KakaoLogin(@Value("${app.kakao.client-id}") String clientId, @Value("${app.kakao.client-secret}") String clientSecret,
                      @Value("${app.public-url}") String publicUrl, @Value("${app.kakao.auth-url}") String authUrl,
                      @Value("${app.kakao.api-url}") String apiUrl) {
        this.clientId = clientId;
        this.clientSecret = clientSecret;
        this.redirectUri = publicUrl + "/login/kakao";
        this.authUrl = authUrl;
        this.apiUrl = apiUrl;
        SimpleClientHttpRequestFactory f = new SimpleClientHttpRequestFactory();
        f.setConnectTimeout(Duration.ofSeconds(3));
        f.setReadTimeout(Duration.ofSeconds(5));
        this.http = RestClient.builder().requestFactory(f).build();
    }

    public boolean enabled() { return !clientId.isBlank() && !clientSecret.isBlank(); }
    public String clientId() { return clientId; }
    public String redirectUri() { return redirectUri; }

    /** email은 카카오가 본인 것으로 확인한 이메일. 동의항목을 켜지 않았거나 확인되지 않았으면 null. */
    public record Account(long id, String email) {}

    public Account accountOf(String code) {
        if (!enabled()) throw new ApiException(HttpStatus.NOT_FOUND, "NOT_FOUND", "카카오 로그인을 쓸 수 없습니다.");
        var form = new LinkedMultiValueMap<String, String>();
        form.add("grant_type", "authorization_code");
        form.add("client_id", clientId);
        form.add("client_secret", clientSecret);
        form.add("redirect_uri", redirectUri);
        form.add("code", code);
        try {
            String token = text(http.post().uri(authUrl + "/oauth/token").contentType(MediaType.APPLICATION_FORM_URLENCODED)
                .body(form).retrieve().body(JsonNode.class), "access_token");
            JsonNode me = http.get().uri(apiUrl + "/v2/user/me").headers(h -> h.setBearerAuth(token)).retrieve().body(JsonNode.class);
            return new Account(Long.parseLong(text(me, "id")), email(me.path("kakao_account")));
        } catch (HttpClientErrorException.BadRequest e) { // 이미 썼거나 만료된 코드
            throw new ApiException(HttpStatus.BAD_REQUEST, "KAKAO_CODE_INVALID", "카카오 로그인이 만료됐습니다. 다시 시도해 주세요.");
        } catch (RestClientException | IllegalStateException e) {
            log.warn("카카오 로그인 실패: {}", e.getClass().getSimpleName()); // 응답에 토큰이 섞일 수 있어 내용은 남기지 않는다
            throw new ApiException(HttpStatus.BAD_GATEWAY, "KAKAO_UNAVAILABLE", "카카오에 연결하지 못했습니다. 잠시 뒤 다시 시도해 주세요.");
        }
    }

    private static String email(JsonNode account) {
        boolean confirmed = account.path("is_email_valid").asBoolean() && account.path("is_email_verified").asBoolean();
        return confirmed && account.hasNonNull("email") ? account.get("email").asText() : null;
    }

    private static String text(JsonNode body, String field) {
        if (body == null || !body.hasNonNull(field)) throw new IllegalStateException("카카오 응답에 " + field + "가 없음");
        return body.get(field).asText();
    }
}
