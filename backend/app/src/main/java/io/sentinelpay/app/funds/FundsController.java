package io.sentinelpay.app.funds;

import io.sentinelpay.app.access.RequestActorPrincipal;
import io.sentinelpay.app.api.ApiException;
import io.sentinelpay.domain.access.AccessAction;
import io.sentinelpay.domain.access.ActorPrincipal;
import io.sentinelpay.domain.access.AuthorizationService;
import io.sentinelpay.domain.model.ChainId;
import io.sentinelpay.domain.model.EvmAddress;
import io.sentinelpay.domain.payment.MerchantId;
import io.sentinelpay.funds.Asset;
import io.sentinelpay.funds.AssetBalance;
import io.sentinelpay.funds.AssetRegistry;
import io.sentinelpay.funds.Deposit;
import io.sentinelpay.funds.FundsStore;
import io.sentinelpay.funds.LedgerEntry;
import io.sentinelpay.funds.LedgerJournal;
import jakarta.servlet.http.HttpServletRequest;
import java.math.BigInteger;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Tenant-scoped, read-only deposit, balance, and append-only journal evidence. */
@RestController
@RequestMapping("/api/v1")
class FundsController {
  private final FundsStore funds;
  private final AssetRegistry assets;
  private final AuthorizationService authorization;

  FundsController(
      FundsStore funds, AssetRegistry assets, AuthorizationService authorization) {
    this.funds = funds;
    this.assets = assets;
    this.authorization = authorization;
  }

  @GetMapping("/deposits")
  List<DepositResponse> deposits(HttpServletRequest request) {
    MerchantId merchant = authorizedMerchant(request);
    return funds.findDepositsByMerchant(merchant).stream().map(this::depositResponse).toList();
  }

  @GetMapping("/deposits/{depositId}")
  DepositResponse deposit(@PathVariable UUID depositId, HttpServletRequest request) {
    MerchantId merchant = authorizedMerchant(request);
    Deposit deposit =
        funds
            .findDeposit(depositId)
            .filter(found -> found.merchantId().equals(merchant))
            .orElseThrow(FundsController::notFound);
    return depositResponse(deposit);
  }

  @GetMapping("/balances")
  BalanceResponse balance(
      @RequestParam long chainId,
      @RequestParam String tokenAddress,
      HttpServletRequest request) {
    MerchantId merchant = authorizedMerchant(request);
    Asset asset =
        assets
            .find(new ChainId(chainId), EvmAddress.parse(tokenAddress))
            .filter(Asset::enabled)
            .orElseThrow(FundsController::notFound);
    return BalanceResponse.from(asset, funds.balance(merchant, asset.id()));
  }

  @GetMapping("/ledger/journals")
  List<JournalResponse> journals(HttpServletRequest request) {
    MerchantId merchant = authorizedMerchant(request);
    return funds.findJournalsByMerchant(merchant).stream().map(JournalResponse::from).toList();
  }

  @GetMapping("/ledger/journals/{journalId}/entries")
  List<EntryResponse> entries(@PathVariable UUID journalId, HttpServletRequest request) {
    MerchantId merchant = authorizedMerchant(request);
    LedgerJournal journal =
        funds
            .findJournal(journalId)
            .filter(found -> found.merchantId().equals(merchant))
            .orElseThrow(FundsController::notFound);
    return journal.entries().stream().map(EntryResponse::from).toList();
  }

  private MerchantId authorizedMerchant(HttpServletRequest request) {
    ActorPrincipal actor =
        RequestActorPrincipal.find(request)
            .orElseThrow(
                () ->
                    new ApiException(
                        "UNAUTHENTICATED",
                        HttpStatus.UNAUTHORIZED,
                        "Authentication is required."));
    List<String> scopes =
        actor.merchantScopes().stream().filter(scope -> !scope.equals("*")).toList();
    if (scopes.size() != 1) {
      throw new ApiException(
          "INVALID_REQUEST",
          HttpStatus.BAD_REQUEST,
          "A single merchant scope is required for this funds request.");
    }
    MerchantId merchant = new MerchantId(scopes.getFirst());
    authorization.authorize(actor, merchant.value(), AccessAction.READ_FUNDS);
    return merchant;
  }

  private DepositResponse depositResponse(Deposit deposit) {
    Asset asset = assets.findById(deposit.assetId()).orElseThrow(FundsController::notFound);
    return DepositResponse.from(deposit, asset);
  }

  private static ApiException notFound() {
    return new ApiException(
        "RESOURCE_NOT_FOUND", HttpStatus.NOT_FOUND, "Funds evidence was not found.");
  }

  record DepositResponse(
      UUID depositId,
      String walletReference,
      long chainId,
      String tokenAddress,
      int tokenDecimals,
      String tokenSymbol,
      String transactionHash,
      BigInteger logIndex,
      String sender,
      String recipient,
      String amountAtomic,
      BigInteger blockNumber,
      String blockHash,
      String status,
      UUID creditJournalId,
      UUID reversalJournalId,
      Instant detectedAt,
      Instant updatedAt) {
    static DepositResponse from(Deposit deposit, Asset asset) {
      return new DepositResponse(
          deposit.id(),
          deposit.walletReference(),
          asset.chainId().value(),
          asset.tokenAddress().canonical(),
          asset.decimals(),
          asset.symbol(),
          deposit.eventKey().transactionHash().value(),
          deposit.eventKey().logIndex(),
          deposit.sender().canonical(),
          deposit.recipient().canonical(),
          deposit.amount().value(),
          deposit.blockNumber(),
          deposit.blockHash(),
          deposit.status().name(),
          deposit.creditJournalId(),
          deposit.reversalJournalId(),
          deposit.detectedAt(),
          deposit.updatedAt());
    }
  }

  record BalanceResponse(
      long chainId,
      String tokenAddress,
      int decimals,
      String symbol,
      String availableAtomic,
      String frozenAtomic) {
    static BalanceResponse from(Asset asset, AssetBalance balance) {
      return new BalanceResponse(
          asset.chainId().value(),
          asset.tokenAddress().canonical(),
          asset.decimals(),
          asset.symbol(),
          balance.available().value(),
          balance.frozen().value());
    }
  }

  record JournalResponse(
      UUID journalId,
      UUID assetId,
      String journalType,
      String businessKey,
      UUID originalJournalId,
      String debitTotalAtomic,
      String creditTotalAtomic,
      Instant createdAt) {
    static JournalResponse from(LedgerJournal journal) {
      return new JournalResponse(
          journal.id(),
          journal.assetId(),
          journal.type().name(),
          journal.businessKey(),
          journal.originalJournalId(),
          journal.debitTotal().toString(),
          journal.creditTotal().toString(),
          journal.createdAt());
    }
  }

  record EntryResponse(
      UUID entryId,
      String accountType,
      String direction,
      String amountAtomic,
      Instant createdAt) {
    static EntryResponse from(LedgerEntry entry) {
      return new EntryResponse(
          entry.id(),
          entry.accountType().name(),
          entry.direction().name(),
          entry.amount().value(),
          entry.createdAt());
    }
  }
}
