package io.sentinelpay.chain.gateway;

import io.sentinelpay.domain.model.EvmAddress;
import io.sentinelpay.domain.payment.PaymentIntent;
import java.util.List;
import java.util.Objects;
import org.web3j.abi.FunctionEncoder;
import org.web3j.abi.datatypes.Address;
import org.web3j.abi.datatypes.Function;
import org.web3j.abi.datatypes.Type;
import org.web3j.abi.datatypes.generated.Bytes32;
import org.web3j.abi.datatypes.generated.Uint256;
import org.web3j.crypto.Hash;
import org.web3j.utils.Numeric;

/** Builds ERC-20 approve and PaymentRouter pay calldata without creating, signing, or sending a transaction. */
public final class PaymentRouterRequestFactory {
  public PaymentTransactionRequest create(
      PaymentIntent payment, EvmAddress signerAddress, EvmAddress routerAddress) {
    Objects.requireNonNull(payment, "Payment intent must not be null");
    Objects.requireNonNull(signerAddress, "Signer address must not be null");
    Objects.requireNonNull(routerAddress, "Router address must not be null");

    String reference = Hash.sha3String(payment.paymentReference());
    ContractCall approval =
        new ContractCall(
            payment.token().address(),
            encode("approve", List.of(new Address(routerAddress.canonical()), new Uint256(payment.amount().asBigInteger()))));
    PaymentRouterCall pay =
        new PaymentRouterCall(
            routerAddress,
            encode(
                "pay",
                List.of(
                    new Address(payment.token().address().canonical()),
                    new Address(payment.recipient().canonical()),
                    new Uint256(payment.amount().asBigInteger()),
                    new Bytes32(Numeric.hexStringToByteArray(reference)))),
            reference);
    return new PaymentTransactionRequest(
        payment.id(), payment.chainId(), signerAddress, payment.amount(), approval, pay);
  }

  private static String encode(String name, List<Type> inputs) {
    return FunctionEncoder.encode(new Function(name, inputs, List.of()));
  }
}
