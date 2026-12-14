package com.plantplatform.service;

import com.plantplatform.config.AuthProperties;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class AuthServiceTest {

    private static final class MutableClock extends Clock {
        private Instant instant;

        private MutableClock(Instant initial) {
            this.instant = initial;
        }

        void advanceSeconds(long seconds) {
            this.instant = this.instant.plusSeconds(seconds);
        }

        @Override
        public ZoneId getZone() {
            return ZoneId.of("UTC");
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return instant;
        }
    }

    @Test
    void allowAnyLoginAcceptsEmptyCredentialsAndCustomUsernamesAsAdmin() {
        AuthProperties props = new AuthProperties();
        props.setAllowAnyLogin(true);
        AuthService service = new AuthService(props);

        AuthService.AuthSession emptySession = service.login("", "");
        assertEquals("admin", emptySession.user().username());
        assertEquals("平台管理员", emptySession.user().displayName());
        assertEquals(AuthService.ROLE_ADMIN, emptySession.user().role());
        assertEquals(List.of("ALL"), emptySession.user().permissions());
        assertTrue(service.authenticate(emptySession.token()).isPresent());

        AuthService.AuthSession customSession = service.login("  engineer01 ", "");
        assertEquals("engineer01", customSession.user().username());
        assertEquals("engineer01", customSession.user().displayName());
        assertEquals(AuthService.ROLE_ADMIN, customSession.user().role());
        assertTrue(service.authenticate(customSession.token()).isPresent());
    }

    @Test
    void strictModeRejectsInvalidCredentialsAndAcceptsValidOnes() {
        AuthProperties props = new AuthProperties();
        props.setAllowAnyLogin(false);
        props.setDefaultUsername("admin");
        props.setAdminPassword("s3cret!");
        AuthService service = new AuthService(props);

        ResponseStatusException badPassword = assertThrows(
                ResponseStatusException.class,
                () -> service.login("admin", "wrong")
        );
        assertEquals(HttpStatus.UNAUTHORIZED, badPassword.getStatusCode());

        ResponseStatusException emptyCreds = assertThrows(
                ResponseStatusException.class,
                () -> service.login("", "")
        );
        assertEquals(HttpStatus.UNAUTHORIZED, emptyCreds.getStatusCode());

        AuthService.AuthSession valid = service.login("admin", "s3cret!");
        assertEquals("admin", valid.user().username());
        assertEquals(AuthService.ROLE_ADMIN, valid.user().role());
    }

    @Test
    void sessionExpiresAfterIdleAndHardLimitsAndAfterLogout() {
        MutableClock clock = new MutableClock(Instant.parse("2026-12-14T00:00:00Z"));
        AuthProperties props = new AuthProperties();
        props.setSessionTimeoutMinutes(10);
        props.setMaxSessionHours(1);
        AuthService service = new AuthService(props, clock);

        AuthService.AuthSession session = service.login("admin", "");
        String token = session.token();

        // Advance 9 minutes -> still valid and slides idle window
        clock.advanceSeconds(9 * 60);
        assertTrue(service.authenticate(token).isPresent());

        // Advance another 11 minutes -> idle expired
        clock.advanceSeconds(11 * 60);
        assertTrue(service.authenticate(token).isEmpty());

        // Fresh session expires at hard deadline (1 hour) even with continuous activity
        AuthService.AuthSession session2 = service.login("admin", "");
        String token2 = session2.token();
        for (int i = 0; i < 7; i++) {
            clock.advanceSeconds(8 * 60);
            assertTrue(service.authenticate(token2).isPresent());
        }
        clock.advanceSeconds(5 * 60);
        assertTrue(service.authenticate(token2).isEmpty());

        // Logout immediately invalidates
        AuthService.AuthSession session3 = service.login("admin", "");
        assertTrue(service.authenticate(session3.token()).isPresent());
        service.logout(session3.token());
        assertTrue(service.authenticate(session3.token()).isEmpty());
    }
}
