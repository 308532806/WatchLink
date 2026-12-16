package io.github.watchlink.xposed;

import java.lang.ref.WeakReference;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.List;

/** Ownership evidence from the native show callback and Calendar's own card model. */
final class CalendarActionTarget {
    record Occurrence(Class<?> type, long id, long alarmTime) {
        static Occurrence read(Object info) throws ReflectiveOperationException {
            if (info == null) return null;
            Class<?> type = info.getClass();
            long id = (long) type.getMethod("getTargetId").invoke(info);
            long at = (long) type.getMethod("getAlarmTime").invoke(info);
            return id > 0 && at > 0 ? new Occurrence(type, id, at) : null;
        }
    }

    interface CardOccurrence { Occurrence read(Object card) throws ReflectiveOperationException; }

    private final WeakReference<Object> nativeBean;
    private final WeakReference<Object> nativeListener;
    private final WeakReference<Object> nativeInfo;
    final Occurrence occurrence;

    CalendarActionTarget(Object bean, Object listener, Occurrence occurrence) {
        this(bean, listener, null, occurrence);
    }

    CalendarActionTarget(Object bean, Object listener, Object info, Occurrence occurrence) {
        nativeBean = new WeakReference<>(bean);
        nativeListener = new WeakReference<>(listener);
        nativeInfo = new WeakReference<>(info);
        this.occurrence = occurrence;
    }

    boolean sameArguments(Object bean, Object listener) {
        return nativeBean.get() == bean && nativeListener.get() == listener;
    }

    boolean sameNativeInfo(Object info) {
        return info != null && nativeInfo.get() == info;
    }

    Object listener() {
        return nativeListener.get();
    }

    Object matchingCard(List<?> cards, CardOccurrence identify) throws ReflectiveOperationException {
        if (occurrence == null || cards == null) return null;
        Object match = null;
        for (Object card : cards) {
            Occurrence key = identify.read(card);
            if (key == null) return null;
            if (!occurrence.equals(key)) continue;
            if (match != null) return null;
            match = card;
        }
        return match;
    }

    // Calendar 17.6.30 binds both objects as static fields on the lock screen and as
    // instance fields on the top window. Renames are safe; missing/ambiguous fields fail closed.
    boolean ownsUi(Object ui, Class<?> listenerType, Class<?> beanType, boolean staticFields) throws IllegalAccessException {
        Object listener = nativeListener.get();
        Object bean = nativeBean.get();
        if (ui == null || listener == null || bean == null) return false;
        boolean boundListener = false, boundBean = false;
        for (Class<?> type = ui.getClass(); type != null && type.getClassLoader() == ui.getClass().getClassLoader();
             type = type.getSuperclass()) {
            for (Field field : type.getDeclaredFields()) {
                if (Modifier.isStatic(field.getModifiers()) != staticFields) continue;
                if (listenerType.isAssignableFrom(field.getType())) {
                    field.setAccessible(true);
                    if (boundListener || field.get(ui) != listener) return false;
                    boundListener = true;
                } else if (beanType.isAssignableFrom(field.getType())) {
                    field.setAccessible(true);
                    if (boundBean || field.get(ui) != bean) return false;
                    boundBean = true;
                }
            }
        }
        return boundBean && boundListener;
    }
}
