package com.amazon.aws.tray_app.tray;

import dorkbox.systemTray.SystemTray;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.springframework.context.annotation.ConditionContext;
import org.springframework.core.env.Environment;
import org.springframework.core.type.AnnotatedTypeMetadata;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class SystemTraySupportConditionTest {

    private final SystemTraySupportCondition condition = new SystemTraySupportCondition();

    @Test
    void whenTrayDisabledByProperty_matchesIsFalseWithoutCheckingSystemTray() {
        ConditionContext context = contextWithTrayEnabled(false);

        try (MockedStatic<SystemTray> tray = mockStatic(SystemTray.class)) {
            assertFalse(condition.matches(context, mock(AnnotatedTypeMetadata.class)));
            tray.verifyNoInteractions();
        }
    }

    @Test
    void whenSystemTrayIsAvailable_matchesIsTrue() {
        ConditionContext context = contextWithTrayEnabled(true);

        try (MockedStatic<SystemTray> tray = mockStatic(SystemTray.class)) {
            tray.when(SystemTray::get).thenReturn(mock(SystemTray.class));

            assertTrue(condition.matches(context, mock(AnnotatedTypeMetadata.class)));
        }
    }

    @Test
    void whenSystemTrayGetReturnsNull_matchesIsFalse() {
        ConditionContext context = contextWithTrayEnabled(true);

        try (MockedStatic<SystemTray> tray = mockStatic(SystemTray.class)) {
            tray.when(SystemTray::get).thenReturn(null);

            assertFalse(condition.matches(context, mock(AnnotatedTypeMetadata.class)));
        }
    }

    @Test
    void whenSystemTrayGetThrows_matchesIsFalseRatherThanPropagating() {
        ConditionContext context = contextWithTrayEnabled(true);

        try (MockedStatic<SystemTray> tray = mockStatic(SystemTray.class)) {
            tray.when(SystemTray::get).thenThrow(new IllegalStateException("not supported in this platform"));

            assertFalse(condition.matches(context, mock(AnnotatedTypeMetadata.class)));
        }
    }

    private ConditionContext contextWithTrayEnabled(boolean enabled) {
        Environment environment = mock(Environment.class);
        when(environment.getProperty("tray.enabled", Boolean.class, true)).thenReturn(enabled);
        ConditionContext context = mock(ConditionContext.class);
        when(context.getEnvironment()).thenReturn(environment);
        return context;
    }
}
