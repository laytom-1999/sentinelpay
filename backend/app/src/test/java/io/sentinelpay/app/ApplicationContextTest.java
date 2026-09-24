package io.sentinelpay.app;

import static org.assertj.core.api.Assertions.assertThat;

import io.sentinelpay.chain.signing.SignerType;
import io.sentinelpay.chain.signing.SigningProvider;
import io.sentinelpay.mcp.ReadOnlyMcpToolAdapter;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;

@SpringBootTest
class ApplicationContextTest {

    @Autowired
    private ApplicationContext applicationContext;

    @Autowired
    private SigningProvider signingProvider;

    @Test
    void loadsApplicationContext() {
        assertThat(applicationContext).isNotNull();
        assertThat(signingProvider.type()).isEqualTo(SignerType.DISABLED);
        assertThat(applicationContext.getBeansOfType(ReadOnlyMcpToolAdapter.class)).isEmpty();
    }
}
