package com.example.demo.application.factory;

import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

import com.example.demo.application.port.out.OutboundApiResponseValidatorPort;
import com.example.demo.application.shared.outbound.context.OutboundApiRequestInfo;

/**
 * 外部系統回應檢核器 Factory（使用不可變 Map 存取）
 *
 * <p>
 * 依系統代碼選擇對應的 {@link OutboundApiResponseValidatorPort} 實作，於執行期達到 O(1) 查找。
 * 此為純 POJO 設計，依賴由外部 Configuration 負責傳入。
 * 若找不到對應系統的 Validator，將回傳共用單例的預設放行 Validator（Null Object Pattern）。
 * </p>
 */
public class OutboundApiResponseValidatorFactory {

	/**
	 * 預設放行 Validator 單例（Null Object Singleton），避免每次查詢皆重複建立匿名內部類實例
	 */
	private static final OutboundApiResponseValidatorPort DEFAULT_VALIDATOR = new OutboundApiResponseValidatorPort() {
		@Override
		public String supportSystem() {
			return "DEFAULT";
		}

		@Override
		public void validate(Object response, OutboundApiRequestInfo context) {
			// 預設放行，不做任何業務檢核
		}
	};

	/**
	 * system → OutboundApiResponseValidatorPort 的不可變映射表
	 */
	private final Map<String, OutboundApiResponseValidatorPort> validatorMap;

	/**
	 * 建構函數：接收 Validator List 並建立不可變索引表，key 為 {@link OutboundApiResponseValidatorPort#supportSystem()}
	 *
	 * <p>
	 * 採用 {@link Collectors#toUnmodifiableMap}，若偵測到重複註冊相同系統代碼將於啟動期立即 Fail-Fast。
	 * </p>
	 *
	 * @param validators 所有已註冊的 Validator 實作
	 * @throws IllegalStateException 若存在重複的 supportSystem()
	 */
	public OutboundApiResponseValidatorFactory(List<OutboundApiResponseValidatorPort> validators) {
		this.validatorMap = validators.stream().collect(
				Collectors.toUnmodifiableMap(OutboundApiResponseValidatorPort::supportSystem, Function.identity()));
	}

	/**
	 * 依外部系統代碼取得對應的 {@link OutboundApiResponseValidatorPort}
	 *
	 * @param system 外部系統代碼（如 AuthService / ERP / CRM）
	 * @return 對應系統的 Validator；若未註冊則回傳共用單例的預設放行 Validator
	 */
	public OutboundApiResponseValidatorPort getValidator(String system) {
		return validatorMap.getOrDefault(system, DEFAULT_VALIDATOR);
	}
}
