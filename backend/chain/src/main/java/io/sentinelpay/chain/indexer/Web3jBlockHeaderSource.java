package io.sentinelpay.chain.indexer;

import io.sentinelpay.domain.model.ChainId;
import java.io.IOException;
import java.math.BigInteger;
import java.util.Objects;
import java.util.Optional;
import org.web3j.protocol.Web3j;
import org.web3j.protocol.core.DefaultBlockParameter;
import org.web3j.protocol.core.methods.response.EthBlock;

/** Read-only web3j header lookup. It never submits transactions or reads account state. */
public final class Web3jBlockHeaderSource implements BlockHeaderSource {
  private final Web3j web3j;

  public Web3jBlockHeaderSource(Web3j web3j) {
    this.web3j = Objects.requireNonNull(web3j, "Web3j client must not be null");
  }

  @Override
  public BlockHeader byNumber(ChainId chainId, BigInteger blockNumber) {
    Objects.requireNonNull(chainId, "Chain ID must not be null");
    Objects.requireNonNull(blockNumber, "Block number must not be null");
    try {
      EthBlock.Block block =
          web3j.ethGetBlockByNumber(DefaultBlockParameter.valueOf(blockNumber), false).send().getBlock();
      if (block == null) {
        throw new IllegalStateException("Block " + blockNumber + " is not available on the RPC node");
      }
      return toHeader(chainId, block);
    } catch (IOException exception) {
      throw new IllegalStateException("Block header lookup failed for block " + blockNumber, exception);
    }
  }

  @Override
  public Optional<BlockHeader> byHash(ChainId chainId, String blockHash) {
    Objects.requireNonNull(chainId, "Chain ID must not be null");
    Objects.requireNonNull(blockHash, "Block hash must not be null");
    try {
      EthBlock.Block block = web3j.ethGetBlockByHash(HexValues.hash(blockHash, "Block hash"), false).send().getBlock();
      return Optional.ofNullable(block).map(value -> toHeader(chainId, value));
    } catch (IOException exception) {
      throw new IllegalStateException("Block header lookup failed for hash " + blockHash, exception);
    }
  }

  private static BlockHeader toHeader(ChainId chainId, EthBlock.Block block) {
    return new BlockHeader(
        chainId, block.getNumber(), block.getHash().toLowerCase(), block.getParentHash().toLowerCase());
  }
}
