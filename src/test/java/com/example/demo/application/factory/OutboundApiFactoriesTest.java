package com.example.demo.application.factory;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.example.demo.application.port.out.OutboundApiRequestHandlerPort;
import com.example.demo.application.port.out.OutboundApiResponseHandlerPort;
import com.example.demo.application.port.out.OutboundApiResponseValidatorPort;
import com.example.demo.application.shared.outbound.context.OutboundApiRequestInfo;

@DisplayName("Outbound API 策略工廠（Factories）單元測試")
class OutboundApiFactoriesTest {

	/**
	 * Feature: OutboundApiRequestHandlerFactory 路由與異常防護
	 * Scenario: 依已註冊的外部系統代碼取得對應 RequestHandler，查無系統時 Fail-Fast
	 * Given: 註冊支援 "AuthService" 的 OutboundApiRequestHandlerPort
	 * When: 分別以 "AuthService" 與未註冊的 "ERP" 查詢 getHandler
	 * Then: "AuthService" 回傳對應實作，"ERP" 拋出 IllegalStateException
	 */
	@Test
	@DisplayName("RequestHandlerFactory：正常取得對應 Handler，查無系統時拋出 IllegalStateException")
	void requestHandlerFactory_getHandler_andFailFast() {
		// Given
		OutboundApiRequestHandlerPort authHandler = mock(OutboundApiRequestHandlerPort.class);
		when(authHandler.supportSystem()).thenReturn("AuthService");
		OutboundApiRequestHandlerFactory factory = new OutboundApiRequestHandlerFactory(List.of(authHandler));

		// When & Then
		assertThat(factory.getHandler("AuthService")).isSameAs(authHandler);
		assertThatThrownBy(() -> factory.getHandler("ERP"))
				.isInstanceOf(IllegalStateException.class)
				.hasMessageContaining("No OutboundApiRequestHandler for system: ERP");
	}

	/**
	 * Feature: OutboundApiRequestHandlerFactory 重複註冊防護
	 * Scenario: 兩個 RequestHandler 宣告相同 supportSystem 時，啟動建構期即拋出例外
	 * Given: 兩個皆回傳 "AuthService" 的 OutboundApiRequestHandlerPort
	 * When: 建構 OutboundApiRequestHandlerFactory
	 * Then: 拋出 IllegalStateException 防止靜默覆蓋
	 */
	@Test
	@DisplayName("RequestHandlerFactory：重複註冊相同 system 時 Fail-Fast")
	void requestHandlerFactory_duplicateSystem_throwsIllegalStateException() {
		// Given
		OutboundApiRequestHandlerPort h1 = mock(OutboundApiRequestHandlerPort.class);
		OutboundApiRequestHandlerPort h2 = mock(OutboundApiRequestHandlerPort.class);
		when(h1.supportSystem()).thenReturn("AuthService");
		when(h2.supportSystem()).thenReturn("AuthService");

		// When & Then
		assertThatThrownBy(() -> new OutboundApiRequestHandlerFactory(List.of(h1, h2)))
				.isInstanceOf(IllegalStateException.class);
	}

	/**
	 * Feature: OutboundApiResponseHandlerFactory 路由與異常防護
	 * Scenario: 依已註冊系統取得 ResponseHandler，查無系統時拋出正確例外訊息
	 * Given: 註冊支援 "AuthService" 的 OutboundApiResponseHandlerPort
	 * When: 分別以 "AuthService" 與未註冊的 "CRM" 查詢 getHandler
	 * Then: "AuthService" 回傳對應實作，"CRM" 拋出含 "No OutboundApiResponseHandler for system: CRM" 的 IllegalStateException
	 */
	@Test
	@DisplayName("ResponseHandlerFactory：正常取得對應 Handler，查無系統時拋出正確訊息之 IllegalStateException")
	void responseHandlerFactory_getHandler_andFailFast() {
		// Given
		OutboundApiResponseHandlerPort authHandler = mock(OutboundApiResponseHandlerPort.class);
		when(authHandler.supportSystem()).thenReturn("AuthService");
		OutboundApiResponseHandlerFactory factory = new OutboundApiResponseHandlerFactory(List.of(authHandler));

		// When & Then
		assertThat(factory.getHandler("AuthService")).isSameAs(authHandler);
		assertThatThrownBy(() -> factory.getHandler("CRM"))
				.isInstanceOf(IllegalStateException.class)
				.hasMessageContaining("No OutboundApiResponseHandler for system: CRM");
	}

	/**
	 * Feature: OutboundApiResponseValidatorFactory 路由與 Null Object 單例放行
	 * Scenario: 查無對應系統時回傳共用單例 DEFAULT_VALIDATOR 且安全放行，不重複建立物件
	 * Given: 僅註冊支援 "AuthService" 的 OutboundApiResponseValidatorPort
	 * When: 查詢 "AuthService" 及兩次查詢未註冊系統 "PAYMENT" / "WMS"
	 * Then: "AuthService" 回傳註冊實作；兩次未命中回傳完全相同的 DEFAULT_VALIDATOR 實例且 validate 不拋出例外
	 */
	@Test
	@DisplayName("ResponseValidatorFactory：正常路由與未註冊時回傳共用單例 DEFAULT_VALIDATOR")
	void responseValidatorFactory_getValidator_andDefaultSingleton() {
		// Given
		OutboundApiResponseValidatorPort authValidator = mock(OutboundApiResponseValidatorPort.class);
		when(authValidator.supportSystem()).thenReturn("AuthService");
		OutboundApiResponseValidatorFactory factory = new OutboundApiResponseValidatorFactory(List.of(authValidator));

		// When
		OutboundApiResponseValidatorPort matched = factory.getValidator("AuthService");
		OutboundApiResponseValidatorPort fallback1 = factory.getValidator("PAYMENT");
		OutboundApiResponseValidatorPort fallback2 = factory.getValidator("WMS");

		// Then
		assertThat(matched).isSameAs(authValidator);
		assertThat(fallback1).isSameAs(fallback2);
		assertThat(fallback1.supportSystem()).isEqualTo("DEFAULT");
		assertThatCode(() -> fallback1.validate("ok", OutboundApiRequestInfo.builder().system("PAYMENT").build()))
				.doesNotThrowAnyException();
	}

	/**
	 * Feature: OutboundApiResponseValidatorFactory 重複註冊防護
	 * Scenario: 兩個 Validator 宣告相同 supportSystem 時，啟動建構期即 Fail-Fast
	 * Given: 兩個皆回傳 "AuthService" 的 OutboundApiResponseValidatorPort
	 * When: 建構 OutboundApiResponseValidatorFactory
	 * Then: 拋出 IllegalStateException
	 */
	@Test
	@DisplayName("ResponseValidatorFactory：重複註冊相同 system 時 Fail-Fast")
	void responseValidatorFactory_duplicateSystem_throwsIllegalStateException() {
		// Given
		OutboundApiResponseValidatorPort v1 = mock(OutboundApiResponseValidatorPort.class);
		OutboundApiResponseValidatorPort v2 = mock(OutboundApiResponseValidatorPort.class);
		when(v1.supportSystem()).thenReturn("AuthService");
		when(v2.supportSystem()).thenReturn("AuthService");

		// When & Then
		assertThatThrownBy(() -> new OutboundApiResponseValidatorFactory(List.of(v1, v2)))
				.isInstanceOf(IllegalStateException.class);
	}
}
