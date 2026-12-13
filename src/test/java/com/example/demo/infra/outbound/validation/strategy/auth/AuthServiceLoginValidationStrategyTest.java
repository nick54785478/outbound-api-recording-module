package com.example.demo.infra.outbound.validation.strategy.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.example.demo.application.shared.outbound.context.OutboundApiRequestInfo;
import com.example.demo.infra.outbound.shared.dto.JwTokenGottenFromAuthData;
import com.example.demo.infra.outbound.shared.exception.OutboundClientException;

@DisplayName("AuthServiceLoginValidationStrategy 單元測試")
class AuthServiceLoginValidationStrategyTest {

	private final AuthServiceLoginValidationStrategy strategy = new AuthServiceLoginValidationStrategy();

	/**
	 * Feature: AuthService 登入回應業務檢核通過
	 * Scenario: 回傳的 JwTokenGottenFromAuthData 包含有效 token 時驗證通過
	 * Given: token 為 "valid-jwt-token" 的 JwTokenGottenFromAuthData
	 * When: 執行 strategy.validate
	 * Then: 不拋出任何例外，且策略識別碼為 AuthService + /api/v1/login
	 */
	@Test
	@DisplayName("Token 存在時，登入回應業務檢核放行")
	void validate_whenTokenPresent_passes() {
		// Given
		JwTokenGottenFromAuthData data = new JwTokenGottenFromAuthData();
		data.setToken("valid-jwt-token");
		OutboundApiRequestInfo context = OutboundApiRequestInfo.builder()
				.system("AuthService").api("/api/v1/login").build();

		// When & Then
		assertThat(strategy.system()).isEqualTo("AuthService");
		assertThat(strategy.api()).isEqualTo("/api/v1/login");
		assertThatCode(() -> strategy.validate(data, context)).doesNotThrowAnyException();
	}

	/**
	 * Feature: AuthService 登入回應業務檢核失敗
	 * Scenario: HTTP 200 但回傳的 JwTokenGottenFromAuthData 中 token 為 null
	 * Given: token 為 null 的 JwTokenGottenFromAuthData
	 * When: 執行 strategy.validate
	 * Then: 拋出錯誤碼為 "FEIGN_FAILED" 的 OutboundClientException
	 */
	@Test
	@DisplayName("Token 為 null 時，拋出 OutboundClientException")
	void validate_whenTokenIsNull_throwsOutboundClientException() {
		// Given
		JwTokenGottenFromAuthData data = new JwTokenGottenFromAuthData();
		data.setToken(null);
		OutboundApiRequestInfo context = OutboundApiRequestInfo.builder()
				.system("AuthService").api("/api/v1/login").build();

		// When & Then
		assertThatThrownBy(() -> strategy.validate(data, context))
				.isInstanceOf(OutboundClientException.class)
				.hasMessageContaining("AuthService token 取得失敗");
	}
}
