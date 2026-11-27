package org.noep.sa4;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.noep.sa4.gateway.mock.server.SyntheticIdentityRegistry;

import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

class SyntheticIdentityRegistryTest {

    @Test
    @DisplayName("generated sample people survive a restart of the simulated providers (DigiLocker can still find them)")
    void generatedPeopleArePersisted(@TempDir Path dir) throws Exception {
        String store = dir.resolve("ids.json").toString();
        var before = new SyntheticIdentityRegistry(new ObjectMapper().findAndRegisterModules(), store);
        var person = before.byIdentityNumber("999912345555").orElseThrow();

        var afterRestart = new SyntheticIdentityRegistry(new ObjectMapper().findAndRegisterModules(), store);
        assertThat(afterRestart.byLoginHint(person.uidToken())).isPresent();
        assertThat(afterRestart.byLoginHint(person.digiLockerId()).orElseThrow().name()).isEqualTo(person.name());
        // reserved range and non-sample numbers are still unknown
        assertThat(afterRestart.byIdentityNumber("999900005555")).isEmpty();
        assertThat(afterRestart.byIdentityNumber("123412341234")).isEmpty();
    }
}
