package io.sentinelpay.app.chain;

import io.sentinelpay.chain.config.ChainConfiguration;
import io.sentinelpay.chain.config.ChainProfile;
import io.sentinelpay.chain.indexer.BlockCursorStore;
import io.sentinelpay.chain.indexer.BlockHeaderSource;
import io.sentinelpay.chain.indexer.CanonicalBlockStore;
import io.sentinelpay.chain.indexer.CanonicalBlockTracker;
import io.sentinelpay.chain.indexer.ChainEventStore;
import io.sentinelpay.chain.indexer.ChainLogSource;
import io.sentinelpay.chain.indexer.ChainRangeProcessor;
import io.sentinelpay.chain.indexer.Erc20TransferEventParser;
import io.sentinelpay.chain.indexer.JdbcBlockCursorStore;
import io.sentinelpay.chain.indexer.JdbcCanonicalBlockStore;
import io.sentinelpay.chain.indexer.JdbcChainEventStore;
import io.sentinelpay.chain.indexer.PaymentRouterEventParser;
import io.sentinelpay.chain.indexer.SafeBlockRangePlanner;
import io.sentinelpay.chain.indexer.SafeChainEventIndexer;
import io.sentinelpay.chain.indexer.Web3jBlockHeaderSource;
import io.sentinelpay.chain.indexer.Web3jChainLogSource;
import io.sentinelpay.chain.transaction.ChainTransactionStore;
import io.sentinelpay.chain.transaction.TransactionRuntimeStore;
import io.sentinelpay.app.observability.ChainIndexerMetrics;
import io.sentinelpay.app.observability.OperationalObservation;
import io.sentinelpay.funds.AssetRegistry;
import io.sentinelpay.funds.DepositAddressRegistry;
import io.sentinelpay.funds.DepositService;
import io.sentinelpay.funds.WithdrawalService;
import io.sentinelpay.funds.Erc20DepositRangeProcessor;
import io.sentinelpay.payment.JdbcTransactionManager;
import io.sentinelpay.payment.OutboxRecorder;
import io.sentinelpay.payment.PaymentIntentRepository;
import io.sentinelpay.payment.PaymentReorgProjectionService;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import javax.sql.DataSource;
import okhttp3.OkHttpClient;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.web3j.protocol.Web3j;
import org.web3j.protocol.http.HttpService;

/** Wires the bounded, read-only chain index loop for an explicit PostgreSQL chain profile. */
@Configuration
@Profile("postgres")
@EnableScheduling
@ConditionalOnProperty(prefix = "sentinelpay.indexer", name = "enabled", havingValue = "true")
class ChainIndexingConfiguration {
  @Bean(destroyMethod = "shutdown")
  Web3j indexerWeb3j(ChainProfile profile, ChainProperties properties) {
    ChainConfiguration chain = properties.requireConfiguration(profile);
    OkHttpClient http =
        new OkHttpClient.Builder()
            .connectTimeout(Duration.ofSeconds(5))
            .readTimeout(Duration.ofSeconds(10))
            .build();
    return Web3j.build(new HttpService(chain.rpcUrl().toString(), http));
  }

  @Bean
  ChainEventStore chainEventStore(DataSource paymentDataSource) {
    return new JdbcChainEventStore(paymentDataSource);
  }

  @Bean
  BlockCursorStore blockCursorStore(DataSource paymentDataSource) {
    return new JdbcBlockCursorStore(paymentDataSource);
  }

  @Bean
  CanonicalBlockStore canonicalBlockStore(DataSource paymentDataSource) {
    return new JdbcCanonicalBlockStore(paymentDataSource);
  }

  @Bean
  BlockHeaderSource blockHeaderSource(Web3j indexerWeb3j) {
    return new Web3jBlockHeaderSource(indexerWeb3j);
  }

  @Bean
  ChainLogSource chainLogSource(Web3j indexerWeb3j) {
    return new Web3jChainLogSource(indexerWeb3j);
  }

  @Bean
  PaymentRouterEventParser paymentRouterEventParser(
      ChainProfile profile, ChainProperties properties) {
    return new PaymentRouterEventParser(
        properties.requireConfiguration(profile).paymentRouterAddress());
  }

  @Bean
  Erc20TransferEventParser erc20TransferEventParser() {
    return new Erc20TransferEventParser();
  }

  @Bean
  ChainRangeProcessor erc20DepositRangeProcessor(
      ChainLogSource logs,
      ChainEventStore chainEvents,
      Erc20TransferEventParser parser,
      AssetRegistry assets,
      DepositAddressRegistry addresses,
      DepositService deposits) {
    return new Erc20DepositRangeProcessor(
        logs, chainEvents, parser, assets, addresses, deposits);
  }

  @Bean
  CanonicalBlockTracker canonicalBlockTracker(
      CanonicalBlockStore canonicalBlocks,
      ChainEventStore chainEvents,
      BlockHeaderSource blockHeaders) {
    return new CanonicalBlockTracker(canonicalBlocks, chainEvents, blockHeaders);
  }

  @Bean
  SafeChainEventIndexer safeChainEventIndexer(
      BlockCursorStore cursors,
      BlockHeaderSource headers,
      ChainLogSource logs,
      PaymentRouterEventParser parser,
      ChainEventStore events,
      CanonicalBlockTracker canonicalBlocks,
      List<ChainRangeProcessor> rangeProcessors,
      @Value("${sentinelpay.indexer.confirmation-buffer:2}") int confirmationBuffer,
      @Value("${sentinelpay.indexer.maximum-batch-size:100}") int maximumBatchSize) {
    return new SafeChainEventIndexer(
        new SafeBlockRangePlanner(confirmationBuffer, maximumBatchSize),
        cursors,
        headers,
        logs,
        parser,
        events,
        canonicalBlocks,
        rangeProcessors);
  }

  @Bean
  PaymentReorgProjectionService paymentReorgProjectionService(
      PaymentIntentRepository payments,
      ChainTransactionStore chainTransactions,
      TransactionRuntimeStore transactionRuntime,
      OutboxRecorder outboxRecorder,
      JdbcTransactionManager transactions,
      Clock paymentClock) {
    return new PaymentReorgProjectionService(
        payments,
        chainTransactions,
        outboxRecorder,
        transactions,
        transactionRuntime,
        paymentClock);
  }

  @Bean
  ChainIndexingWorker chainIndexingWorker(
      SafeChainEventIndexer indexer,
      PaymentReorgProjectionService reorgProjection,
      Web3j indexerWeb3j,
      BlockCursorStore cursors,
      ChainIndexerMetrics indexerMetrics,
      OperationalObservation observations,
      DepositService deposits,
      WithdrawalService withdrawals,
      ChainProfile profile,
      ChainProperties properties,
      @Value("${sentinelpay.indexer.confirmation-buffer:2}") int confirmationBuffer) {
    return new ChainIndexingWorker(
        indexer,
        reorgProjection,
        indexerWeb3j,
        properties.requireConfiguration(profile).chainId(),
        cursors,
        indexerMetrics,
        observations,
        confirmationBuffer,
        deposits,
        properties.requireConfiguration(profile).finalityConfirmations(),
        withdrawals);
  }
}
