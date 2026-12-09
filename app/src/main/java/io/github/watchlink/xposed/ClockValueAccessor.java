package io.github.watchlink.xposed;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;

/** A zero-argument getter or its DEX-verified backing field, bound once at install time. */
@FunctionalInterface
interface ClockValueAccessor {
    Object read(Object receiver) throws ReflectiveOperationException;

    static ClockValueAccessor bind(Class<?> owner, String member, Class<?> valueType, boolean isStatic)
            throws ReflectiveOperationException {
        if (member.startsWith(ClockSymbolResolver.FIELD_PREFIX)) {
            Field field = owner.getDeclaredField(member.substring(ClockSymbolResolver.FIELD_PREFIX.length()));
            if (field.getType() != valueType || field.isSynthetic() || !matches(field.getModifiers(), isStatic))
                throw new NoSuchFieldException("Clock field shape");
            return field::get;
        }
        Method method = owner.getDeclaredMethod(member);
        if (method.getReturnType() != valueType || method.isSynthetic() || !matches(method.getModifiers(), isStatic))
            throw new NoSuchMethodException("Clock getter shape");
        return receiver -> method.invoke(receiver);
    }

    private static boolean matches(int modifiers, boolean isStatic) {
        return Modifier.isPublic(modifiers) && Modifier.isStatic(modifiers) == isStatic;
    }
}
