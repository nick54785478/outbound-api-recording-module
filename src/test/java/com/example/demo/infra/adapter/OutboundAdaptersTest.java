package com.example.demo.infra.adapter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.example.demo.application.shared.command.RecordFailedOutboundApiCommand;
import com.example.demo.application.shared.command.RecordOutboundApiRequestCommand;
import com.example.demo.application.shared.command.RecordSuccessOutboundApiCommand;
import com.example.demo.application.shared.dto.JwTokenGottenResult;
import com.example.demo.application.shared.dto.PermissionGottenResult;
import com.example.demo.application.shared.outbound.auth.command.GetJwTokenFromAuthCommand;
import com.example.demo.application.shared.outbound.auth.query.GetPermissionListFromAuthQuery;
import com.example.demo.application.shared.outbound.context.OutboundApiRequestInfo;
import com.example.demo.infra.outbound.feign.client.AuthFeignClient;
import com.example.demo.infra.outbound.shared.dto.JwTokenGottenFromAuthData;
import com.example.demo.infra.outbound.shared.dto.PermissionGottenFromAuthData;
import com.example.demo.infra.outbound.validation.factory.ApiResponseValidationStrategyFactory;
import com.example.demo.infra.outbound.validation.strategy.base.ApiResponseValidationStrategy;
import com.example.demo.infra.persistence.entity.OutboundApiRecord;
import com.example.demo.infra.persistence.entity.vo.OutboundApiStatus;
import com.example.demo.infra.persistence.repository.OutboundApiRecordRepository;

@ExtendWith(MockitoExtension.class)
@DisplayName("Infrastructure Outbound Adapters 單元測試")
class OutboundAdaptersTest {

	@Mock
	private OutboundApiRecordRepository outboundApiRecordRepository;

	@Mock
	private AuthFeignClient authFeignClient;

	@Mock
	private ApiResponseValidationStrategyFactory strategyFactory;

	/**
	 * Feature: AbstractOutboundApiResponseHandlerAdapter 成功結案與 Hook 觸發
	 * Scenario: 依 savedId 找到紀錄後更新為 SUCCESS、持久化並觸發子類 afterSuccess Hook
	 * Given: 資料庫存在一筆 PENDING 狀態的 OutboundApiRecord 與覆寫 afterSuccess 的客製 Adapter
	 * When: 呼叫 handleSuccess(RecordSuccessOutboundApiCommand)
	 * Then: 實體狀態更新為 SUCCESS、呼叫 repository.save 並觸發 afterSuccess Hook
	 */
	@Test
	@DisplayName("AbstractOutboundApiResponseHandlerAdapter：成功結案並觸發 afterSuccess Hook")
	void abstractResponseHandler_handleSuccess_updatesRecordAndInvokesHook() {
		// Given
		OutboundApiRecord record = OutboundApiRecord.create(
				new RecordOutboundApiRequestCommand("AuthService", "getJwToken", "POST", "/api/v1/login", "{}", null, null)
		);
		when(outboundApiRecordRepository.findById(10L)).thenReturn(Optional.of(record));
		when(outboundApiRecordRepository.save(record)).thenReturn(record);

		AtomicBoolean hookInvoked = new AtomicBoolean(false);
		AbstractOutboundApiResponseHandlerAdapter adapter = new AbstractOutboundApiResponseHandlerAdapter(outboundApiRecordRepository) {
			@Override
			public String supportSystem() {
				return "AuthService";
			}

			@Override
			protected void afterSuccess(OutboundApiRecord saved, RecordSuccessOutboundApiCommand command) {
				hookInvoked.set(true);
			}
		};

		RecordSuccessOutboundApiCommand command = new RecordSuccessOutboundApiCommand(
				10L, "/api/v1/login", "POST", "{\"token\":\"abc\"}", 150L
		);

		// When
		adapter.handleSuccess(command);

		// Then
		assertThat(record.getStatus()).isEqualTo(OutboundApiStatus.SUCCESS);
		assertThat(record.getDurationMs()).isEqualTo(150L);
		verify(outboundApiRecordRepository).save(record);
		assertThat(hookInvoked.get()).isTrue();
	}

	/**
	 * Feature: AbstractOutboundApiResponseHandlerAdapter 失敗結案與 Hook 觸發
	 * Scenario: 依 savedId 找到紀錄後更新為 FAILED、持久化並觸發子類 afterFailure Hook
	 * Given: 資料庫存在一筆 PENDING 狀態的 OutboundApiRecord 與覆寫 afterFailure 的客製 Adapter
	 * When: 呼叫 handleFailure(RecordFailedOutboundApiCommand)
	 * Then: 實體狀態更新為 FAILED、記錄錯誤訊息、呼叫 repository.save 並觸發 afterFailure Hook
	 */
	@Test
	@DisplayName("AbstractOutboundApiResponseHandlerAdapter：失敗結案並觸發 afterFailure Hook")
	void abstractResponseHandler_handleFailure_updatesRecordAndInvokesHook() {
		// Given
		OutboundApiRecord record = OutboundApiRecord.create(
				new RecordOutboundApiRequestCommand("AuthService", "getJwToken", "POST", "/api/v1/login", "{}", null, null)
		);
		when(outboundApiRecordRepository.findById(20L)).thenReturn(Optional.of(record));
		when(outboundApiRecordRepository.save(record)).thenReturn(record);

		AtomicBoolean hookInvoked = new AtomicBoolean(false);
		AbstractOutboundApiResponseHandlerAdapter adapter = new AbstractOutboundApiResponseHandlerAdapter(outboundApiRecordRepository) {
			@Override
			public String supportSystem() {
				return "AuthService";
			}

			@Override
			protected void afterFailure(OutboundApiRecord saved, RecordFailedOutboundApiCommand command) {
				hookInvoked.set(true);
			}
		};

		RecordFailedOutboundApiCommand command = new RecordFailedOutboundApiCommand(
				20L, "/api/v1/login", "HTTP 500", null, "POST", 320L
		);

		// When
		adapter.handleFailure(command);

		// Then
		assertThat(record.getStatus()).isEqualTo(OutboundApiStatus.FAILED);
		assertThat(record.getErrorMessage()).isEqualTo("HTTP 500");
		verify(outboundApiRecordRepository).save(record);
		assertThat(hookInvoked.get()).isTrue();
	}

	/**
	 * Feature: AuthServiceApiResponseHandlerAdapter 查無紀錄防禦
	 * Scenario: 資料庫查無對應 savedId 時應安全略過，不拋出例外亦不執行 save
	 * Given: repository.findById 回傳 Optional.empty()
	 * When: 呼叫 AuthServiceApiResponseHandlerAdapter.handleSuccess
	 * Then: 不呼叫 repository.save
	 */
	@Test
	@DisplayName("AuthServiceApiResponseHandlerAdapter：查無紀錄時安全略過不執行 save")
	void authResponseHandler_whenRecordNotFound_doesNothing() {
		// Given
		AuthServiceApiResponseHandlerAdapter adapter = new AuthServiceApiResponseHandlerAdapter(outboundApiRecordRepository);
		when(outboundApiRecordRepository.findById(999L)).thenReturn(Optional.empty());

		// When
		adapter.handleSuccess(new RecordSuccessOutboundApiCommand(999L, "/api/v1/login", "POST", "{}", 50L));

		// Then
		assertThat(adapter.supportSystem()).isEqualTo("AuthService");
		verify(outboundApiRecordRepository, never()).save(any());
	}

	/**
	 * Feature: AuthServiceClientAdapter 防腐層（ACL）資料轉換
	 * Scenario: 呼叫 Feign Client 後將外部 Data DTO 轉換為應用層 Result，並於回應為 null 時安全回傳 null
	 * Given: AuthFeignClient 回傳 JwTokenGottenFromAuthData 與 PermissionGottenFromAuthData
	 * When: 呼叫 AuthServiceClientAdapter 的 getJwToken 與 getPermissionList
	 * Then: 正確轉換為 JwTokenGottenResult 與 PermissionGottenResult
	 */
	@Test
	@DisplayName("AuthServiceClientAdapter：正確執行 ACL 資料轉換與 null 防護")
	void authServiceClientAdapter_convertsFeignDataToApplicationResult() {
		// Given
		AuthServiceClientAdapter adapter = new AuthServiceClientAdapter(authFeignClient);
		GetJwTokenFromAuthCommand tokenCmd = new GetJwTokenFromAuthCommand("default", "admin", "pwd");
		JwTokenGottenFromAuthData tokenData = new JwTokenGottenFromAuthData();
		tokenData.setToken("jwt-token-001");
		when(authFeignClient.getJwToken(tokenCmd)).thenReturn(tokenData);

		PermissionGottenFromAuthData permData = new PermissionGottenFromAuthData();
		permData.setPermissionList(List.of("READ", "WRITE"));
		when(authFeignClient.getPermissionList("admin")).thenReturn(permData);
		when(authFeignClient.getPermissionList("empty")).thenReturn(null);

		// When
		JwTokenGottenResult tokenResult = adapter.getJwToken(tokenCmd);
		PermissionGottenResult permResult = adapter.getPermissionList(new GetPermissionListFromAuthQuery("admin"));
		PermissionGottenResult nullResult = adapter.getPermissionList(new GetPermissionListFromAuthQuery("empty"));

		// Then
		assertThat(tokenResult).isNotNull();
		assertThat(tokenResult.token()).isEqualTo("jwt-token-001");
		assertThat(permResult).isNotNull();
		assertThat(permResult.permissionList()).containsExactly("READ", "WRITE");
		assertThat(nullResult).isNull();
	}

	/**
	 * Feature: AuthServiceResponseValidatorAdapter 雙層策略路由
	 * Scenario: 依 (AuthService, api) 命中策略時委派驗證，未命中時安全放行
	 * Given: ApiResponseValidationStrategyFactory 針對 /api/v1/login 回傳專屬策略，針對 /api/v1/other 回傳 empty
	 * When: 分別對兩個 API 呼叫 validate
	 * Then: /api/v1/login 呼叫對應策略 validate；/api/v1/other 安全略過
	 */
	@Test
	@DisplayName("AuthServiceResponseValidatorAdapter：依 system 與 api 路由至對應驗證策略")
	void authServiceResponseValidatorAdapter_routesToMatchingStrategy() {
		// Given
		AuthServiceResponseValidatorAdapter adapter = new AuthServiceResponseValidatorAdapter(strategyFactory);
		ApiResponseValidationStrategy loginStrategy = mock(ApiResponseValidationStrategy.class);
		OutboundApiRequestInfo loginCtx = OutboundApiRequestInfo.builder()
				.system("AuthService").api("/api/v1/login").build();
		OutboundApiRequestInfo otherCtx = OutboundApiRequestInfo.builder()
				.system("AuthService").api("/api/v1/other").build();

		when(strategyFactory.get("AuthService", "/api/v1/login")).thenReturn(Optional.of(loginStrategy));
		when(strategyFactory.get("AuthService", "/api/v1/other")).thenReturn(Optional.empty());

		// When
		adapter.validate("payload", loginCtx);
		adapter.validate("payload", otherCtx);

		// Then
		verify(loginStrategy).validate("payload", loginCtx);
	}
}
