package io.sentinelpay.chain.signing;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import org.junit.jupiter.api.Test;
import org.web3j.crypto.Keys;
import org.web3j.crypto.Sign;
import org.web3j.utils.Numeric;

class SigningProviderTest {

  @Test
  void disabledSignerNeverSigns() {
    SigningProvider signer = new DisabledSigner();

    assertEquals(SignerType.DISABLED, signer.type());
    assertTrue(signer.address().isEmpty());
    assertThrows(
        OutgoingTransactionsDisabledException.class,
        () -> signer.signPersonalMessage("payment".getBytes(StandardCharsets.UTF_8)));
  }

  @Test
  void localDevSignerCreatesRecoverableOfflineSignatureWithoutBroadcasting() throws Exception {
    LocalDevSigner signer = new LocalDevSigner(randomPrivateKey());
    byte[] payload = "payment:offline-test".getBytes(StandardCharsets.UTF_8);

    String signature = signer.signPersonalMessage(payload);
    Sign.SignatureData signatureData = signatureData(signature);
    String recoveredAddress =
        Numeric.prependHexPrefix(Keys.getAddress(Sign.signedPrefixedMessageToKey(payload, signatureData)));

    assertEquals(SignerType.LOCAL_DEV, signer.type());
    assertTrue(signature.startsWith("0x"));
    assertEquals(132, signature.length());
    assertFalse(signer.address().isEmpty());
    assertEquals(signer.address().orElseThrow().canonical().toLowerCase(), recoveredAddress.toLowerCase());
  }

  @Test
  void testnetSignerUsesTheSameOfflineOnlyBoundary() {
    TestnetSigner signer = new TestnetSigner(randomPrivateKey());

    assertEquals(SignerType.TESTNET, signer.type());
    assertFalse(signer.address().isEmpty());
    assertTrue(signer.signPersonalMessage("testnet".getBytes(StandardCharsets.UTF_8)).startsWith("0x"));
  }

  private static String randomPrivateKey() {
    byte[] bytes = new byte[32];
    new SecureRandom().nextBytes(bytes);
    bytes[0] |= 1;
    return Numeric.toHexStringNoPrefix(bytes);
  }

  private static Sign.SignatureData signatureData(String signature) {
    byte[] bytes = Numeric.hexStringToByteArray(signature);
    byte[] r = java.util.Arrays.copyOfRange(bytes, 0, 32);
    byte[] s = java.util.Arrays.copyOfRange(bytes, 32, 64);
    byte[] v = java.util.Arrays.copyOfRange(bytes, 64, 65);
    return new Sign.SignatureData(v, r, s);
  }
}
