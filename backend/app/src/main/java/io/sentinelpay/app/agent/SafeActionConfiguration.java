package io.sentinelpay.app.agent;

import io.sentinelpay.agent.action.SafeActionPolicy;
import io.sentinelpay.agent.action.SafeActionPolicyProvider;
import io.sentinelpay.agent.action.SafeActionStore;
import io.sentinelpay.agent.action.SafeErc20ActionService;
import io.sentinelpay.agent.action.WithdrawalSafeActionAdapter;
import io.sentinelpay.chain.config.ChainProfile;
import io.sentinelpay.domain.access.AuthorizationService;
import io.sentinelpay.domain.model.ChainId;
import io.sentinelpay.domain.model.EvmAddress;
import io.sentinelpay.funds.WithdrawalService;
import java.time.Clock;
import java.util.stream.Collectors;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(SafeActionProperties.class)
class SafeActionConfiguration {
  @Bean
  SafeActionPolicyProvider safeActionPolicyProvider(
      SafeActionProperties properties, ChainProfile profile) {
    SafeActionPolicy policy =
        new SafeActionPolicy(
            properties.getPolicyVersion(),
            properties.isEnabled(),
            properties.isKillSwitch(),
            profile,
            properties.getAllowedChainIds().stream()
                .map(ChainId::new)
                .collect(Collectors.toUnmodifiableSet()),
            addresses(properties.getAllowedSignerAddresses()),
            addresses(properties.getAllowedTokenAddresses()),
            addresses(properties.getAllowedRecipientAddresses()),
            properties.getMaximumSingleAmountAtomic(),
            properties.getMaximumCumulativeAmountAtomic(),
            properties.getMaximumGasLimit(),
            properties.getMaximumPriorityFeePerGas(),
            properties.getMaximumFeePerGas(),
            properties.getApprovalTtl(),
            properties.getExecutionLease());
    return SafeActionPolicyProvider.fixed(policy);
  }

  @Bean
  SafeErc20ActionService safeErc20ActionService(
      AuthorizationService authorization,
      SafeActionStore store,
      SafeActionPolicyProvider policies,
      WithdrawalService withdrawals,
      Clock paymentClock) {
    return new SafeErc20ActionService(
        authorization, store, policies, new WithdrawalSafeActionAdapter(withdrawals), paymentClock);
  }

  private static java.util.Set<EvmAddress> addresses(java.util.List<String> values) {
    return values.stream().map(EvmAddress::parse).collect(Collectors.toUnmodifiableSet());
  }
}
