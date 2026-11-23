package com.smartcattle.core_service.testsupport.database;

import org.junit.jupiter.api.Test;
import java.lang.reflect.InvocationTargetException;
import java.net.URI;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class DedicatedTestDatabaseTest {
    private int fixturePort(String value) {
        try { return (int) DedicatedTestDatabase.class.getMethod("requireFixturePort", String.class).invoke(null, value); }
        catch (InvocationTargetException failure) {
            if (failure.getCause() instanceof RuntimeException cause) throw cause;
            throw new AssertionError(failure.getCause());
        } catch (ReflectiveOperationException missing) { throw new AssertionError("Missing restore-fixture port guard", missing); }
    }
    @Test void restoreFixturePortCannotSelectDevelopmentOrRemoteRouting() {
        assertThat(fixturePort(null)).isEqualTo(55432);
        assertThat(fixturePort("55432")).isEqualTo(55432);
        assertThat(fixturePort("15432")).isEqualTo(15432);
        for (String invalid : new String[]{"5432", "6379", "15432/other", "remote:15432", "", " 15432"}) {
            assertThatThrownBy(() -> fixturePort(invalid)).isInstanceOf(IllegalArgumentException.class);
        }
    }
    private URI requireTarget(String value) {
        try {
            return (URI) Class.forName("com.smartcattle.core_service.testsupport.database.DedicatedTestDatabase")
                    .getMethod("requireTarget", String.class).invoke(null, value);
        } catch (InvocationTargetException exception) {
            if (exception.getCause() instanceof RuntimeException cause) throw cause;
            throw new AssertionError(exception.getCause());
        } catch (ReflectiveOperationException exception) {
            throw new AssertionError("Missing dedicated-test-target implementation", exception);
        }
    }

    @Test void acceptsBothExplicitDedicatedLoopbackPorts() {
        for (String host : new String[]{"localhost", "127.0.0.1", "[::1]"}) {
            for (int port : new int[]{55432, 15432}) {
                assertThat(requireTarget("jdbc:postgresql://" + host + ":" + port + "/smartcattle_test").getPort())
                        .isEqualTo(port);
            }
        }
    }

    @Test void rejectsDevRemoteCredentialsFragmentsAndUnknownParameters() {
        for (String url : new String[]{
                "jdbc:postgresql://localhost:5432/smartcattle_test",
                "jdbc:postgresql://localhost:15432/smartcattle",
                "jdbc:postgresql://remote.test:15432/smartcattle_test",
                "jdbc:postgresql://user:secret@localhost:15432/smartcattle_test",
                "jdbc:postgresql://localhost:15432/smartcattle_test#unsafe",
                "jdbc:postgresql://localhost:15432/smartcattle_test?options=-csearch_path=public",
                "jdbc:postgresql://localhost:15432/smartcattle_test?currentSchema=public",
                "jdbc:postgresql://localhost:15432/smartcattle_test?currentSchema=test;drop",
                "jdbc:postgresql://localhost:15432/smartcattle_test?currentSchema=fixture&password=secret",
                "jdbc:postgresql://localhost:15432/%73martcattle_test", "", null}) {
            assertThatThrownBy(() -> requireTarget(url)).isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Test void acceptsOnlySimpleOwnedFixtureSchemaNames() {
        assertThat(requireTarget("jdbc:postgresql://localhost:15432/smartcattle_test?currentSchema=work_time_0123456789abcdef0123456789abcdef")
                .getQuery()).startsWith("currentSchema=work_time_");
    }
}
