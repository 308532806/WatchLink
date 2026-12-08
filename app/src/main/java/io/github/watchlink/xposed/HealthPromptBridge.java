package io.github.watchlink.xposed;

import android.content.Context;
import java.util.ArrayList;
import java.util.List;

/** Installed on the existing purification worker; only the Health main process presents these prompts. */
final class HealthPromptBridge {
    static void install(HealthPurificationBridge owner) {
        if (!owner.isMain || owner.closed || !owner.compatible) return;
        try {
            var info = owner.context.getApplicationInfo();
            List<String> paths = new ArrayList<>(); paths.add(info.sourceDir);
            if (info.splitSourceDirs != null) paths.addAll(List.of(info.splitSourceDirs));
            var symbols = HealthPromptSymbolResolver.resolve(new ApkSymbolCache(owner.context, "health_prompts"), paths.toArray(new String[0]));
            for (String key : HealthPromptSymbolResolver.KEYS) {
                String value = symbols.get(key);
                if (value == null) { owner.event("PROMPT_UNAVAILABLE feature=" + key); continue; }
                for (String symbol : value.split(";")) {
                    String[] parts = symbol.split("#");
                    try {
                        if (key.equals("BindNoticePrompt")) {
                            Class<?> callback = Class.forName("com.huawei.hwbasemgr.IBaseResponseCallback", false, owner.loader);
                            var response = callback.getMethod("onResponse", int.class, Object.class);
                            owner.intercept(parts[0], parts[1], void.class, "prompt." + key, chain -> {
                                if (!owner.active(() -> owner.config.throttlePeriodic())) return chain.proceed();
                                Object reply = chain.getArg(1);
                                if (reply == null) return chain.proceed();
                                // Same continuation as the host's no-dialog branch. Do not write its switch.
                                response.invoke(reply, -1, "switch isn't close");
                                owner.hit("prompt." + key); return null;
                            }, Context.class, callback);
                        } else owner.suppress(parts[0], parts[1], "prompt." + key + "." + parts[0],
                                () -> owner.config.throttlePeriodic(), key.equals("NoticePrompt") ? new Class<?>[]{boolean.class} : new Class<?>[0]);
                    } catch (ReflectiveOperationException | RuntimeException | LinkageError e) { owner.failure("PROMPT_" + key, e); }
                }
            }
            owner.event("PROMPTS_READY groups=" + symbols.size());
        } catch (Exception | LinkageError e) { owner.failure("PROMPTS", e); }
    }
    private HealthPromptBridge() {}
}
