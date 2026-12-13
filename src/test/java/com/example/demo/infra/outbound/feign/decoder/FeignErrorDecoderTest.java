package com.example.demo.infra.outbound.feign.decoder;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.nio.charset.StandardCharsets;
import java.util.Collections;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.example.demo.application.factory.OutboundApiResponseValidatorFactory;
import com.example.demo.application.port.out.OutboundApiResponseValidatorPort;
import com.example.demo.application.shared.outbound.context.ContextHolder;
import com.example.demo.application.shared.outbound.context.OutboundApiRequestInfo;
import com.example.demo.infra.outbound.shared.exception.OutboundClientException;

import feign.Request;
import feign.Response;

@ExtendWith(MockitoExtension.class)
@DisplayName("FeignErrorDecoder 單元測試")
class FeignErrorDecoderTest {

	@Mock
	private OutboundApiResponseValidatorFactory validatorFactory;

	@Mock
	private OutboundApiResponseValidatorPort validatorPort;

	private FeignErrorDecoder decoder;
	private OutboundApiRequestInfo context;

	@BeforeEach
	void setUp() {
		decoder = new FeignErrorDecoder(validatorFactory);
		context = OutboundApiRequestInfo.builder()
				.system("AuthService")
				.httpMethod("POST")
				.url("http://localhost:8088/api/v1/login")
				.api("/api/v1/login")
				.build();
		ContextHolder.setFeignContext(context);
	}

	@AfterEach
	void tearDown() {
		ContextHolder.clear();
	}

	private Response buildResponse(int status, String body) {
		Request request = Request.create(
				Request.HttpMethod.POST,
				"http://localhost:8088/api/v1/login",
				Collections.emptyMap(),
				null,
				StandardCharsets.UTF_8,
				null
		);
		return Response.builder()
				.status(status)
				.reason("Test")
				.request(request)
				.headers(Collections.emptyMap())
				.body(body, StandardCharsets.UTF_8)
				.build();
	}

	/**
	 * Feature: FeignErrorDecoder 攔截非 2xx HTTP 錯誤
	 * Scenario: 外部 API 回傳 HTTP 500 錯誤狀態碼時，轉換為 OutboundClientException
	 * Given: 狀態碼為 500 且包含錯誤 Body 的 Feign Response
	 * When: 呼叫 FeignErrorDecoder.decode
	 * Then: 回傳錯誤碼為 "HTTP_500" 且訊息包含原始 Response Body 的 OutboundClientException
	 */
	@Test
	@DisplayName("HTTP 非 2xx 狀態碼時，封裝並回傳 OutboundClientException")
	void decode_non2xxStatus_returnsOutboundClientException() {
		// Given
		Response response = buildResponse(500, "{\"error\":\"Internal Error\"}");

		// When
		Exception ex = decoder.decode("AuthFeignClient#getJwToken", response);

		// Then
		assertThat(ex).isInstanceOf(OutboundClientException.class);
		OutboundClientException clientEx = (OutboundClientException) ex;
		assertThat(clientEx.getCode()).isEqualTo("HTTP_500");
		assertThat(clientEx.getMessage()).contains("Internal Error");
	}

	/**
	 * Feature: FeignErrorDecoder 處理 HTTP 200 且業務檢核通過
	 * Scenario: 外部 API 回傳 HTTP 200 且 Validator 驗證通過時，回傳 null 放行
	 * Given: 狀態碼為 200 的 Feign Response，且 Validator 檢核未拋出例外
	 * When: 呼叫 FeignErrorDecoder.decode
	 * Then: 委派 validatorFactory.getValidator("AuthService") 檢核並回傳 null
	 */
	@Test
	@DisplayName("HTTP 200 且業務檢核通過時，回傳 null 讓 Feign 正常解碼")
	void decode_200AndValidationPasses_returnsNull() {
		// Given
		Response response = buildResponse(200, "{\"token\":\"valid-token\"}");
		when(validatorFactory.getValidator("AuthService")).thenReturn(validatorPort);

		// When
		Exception ex = decoder.decode("AuthFeignClient#getJwToken", response);

		// Then
		assertThat(ex).isNull();
		verify(validatorPort).validate("{\"token\":\"valid-token\"}", context);
	}

	/**
	 * Feature: FeignErrorDecoder 攔截 HTTP 200 業務檢核失敗
	 * Scenario: 外部 API 回傳 HTTP 200 但業務檢核拋出 OutboundClientException
	 * Given: 狀態碼為 200 的 Feign Response，且 Validator 拋出 OutboundClientException
	 * When: 呼叫 FeignErrorDecoder.decode
	 * Then: 捕獲並回傳該 OutboundClientException
	 */
	@Test
	@DisplayName("HTTP 200 但業務檢核失敗時，回傳驗證策略拋出的例外")
	void decode_200AndValidationFails_returnsBusinessException() {
		// Given
		Response response = buildResponse(200, "{\"token\":null}");
		OutboundClientException businessEx = new OutboundClientException("FEIGN_FAILED", "AuthService token 取得失敗");
		when(validatorFactory.getValidator("AuthService")).thenReturn(validatorPort);
		doThrow(businessEx).when(validatorPort).validate("{\"token\":null}", context);

		// When
		Exception ex = decoder.decode("AuthFeignClient#getJwToken", response);

		// Then
		assertThat(ex).isSameAs(businessEx);
	}
}
