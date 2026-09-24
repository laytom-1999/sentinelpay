package io.sentinelpay.chain.gateway;

import io.sentinelpay.domain.model.AtomicAmount;
import io.sentinelpay.domain.model.EvmAddress;
import java.util.List;
import java.util.Objects;
import org.web3j.abi.FunctionEncoder;
import org.web3j.abi.datatypes.Address;
import org.web3j.abi.datatypes.Function;
import org.web3j.abi.datatypes.generated.Uint256;

/** Builds the standard ERC20 transfer(address,uint256) calldata without signing or broadcasting. */
public final class Erc20TransferRequestFactory {
  public ContractCall create(
      EvmAddress tokenAddress, EvmAddress destination, AtomicAmount amount) {
    Objects.requireNonNull(tokenAddress, "Token address must not be null");
    Objects.requireNonNull(destination, "Destination must not be null");
    Objects.requireNonNull(amount, "Transfer amount must not be null");
    if (!amount.isPositive()) {
      throw new IllegalArgumentException("ERC20 transfer amount must be positive");
    }
    String data =
        FunctionEncoder.encode(
            new Function(
                "transfer",
                List.of(
                    new Address(destination.canonical()),
                    new Uint256(amount.asBigInteger())),
                List.of()));
    return new ContractCall(tokenAddress, data);
  }
}
