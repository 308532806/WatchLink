package io.github.watchlink.xposed;

import com.android.tools.smali.dexlib2.dexbacked.DexBackedDexFile;
import com.android.tools.smali.dexlib2.iface.ClassDef;
import com.android.tools.smali.dexlib2.iface.Method;
import com.android.tools.smali.dexlib2.iface.instruction.NarrowLiteralInstruction;
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction;
import java.io.BufferedInputStream;
import java.io.File;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipFile;
import org.junit.Test;
import static org.junit.Assert.*;

/** Check both Health dictionaries, including meanings of otherwise interchangeable getters/setters. */
public class HealthWechatHostContractTest {
    private static final String PROVIDER = "Lcom/huawei/hwdevice/outofprocess/util/NotificationContentProviderUtil;";
    private static final String RECEIVER = "Lcom/huawei/hwdevice/phoneprocess/receiver/IntegratedServicesReceiver;";
    private static final String COMMAND = "Lcom/huawei/datatype/DeviceCommand;";
    private static final String INFO = "Lcom/huawei/health/devicemgr/business/entity/DeviceInfo;";
    private static final String STRING = "Ljava/lang/String;";
    private static final String DRAWABLE = "Landroid/graphics/drawable/Drawable;";
    private static final String BUNDLE = "Landroid/os/Bundle;";
    private final Map<String, ClassDef> classes = new HashMap<>();

    @Test public void health17010330() throws Exception {
        check(HealthApkFixtures.health17010330(), "ocp", "occ");
    }

    @Test public void health17011300() throws Exception {
        check(HealthApkFixtures.health17011300(), "ocz", "ocj");
    }

    @Test public void refusesUnknownOrMixedRoles() {
        assertNull(HealthWechatSymbols.resolve(null));
        assertNull(HealthWechatSymbols.resolve(sdk("unknown", "j", "ocj", "f", "c")));
        assertNull(HealthWechatSymbols.resolve(sdk("ocz", "unverified", "ocj", "f", "c")));
        var current = HealthWechatSymbols.resolve(sdk("ocz", "j", "ocj", "f", "c"));
        assertEquals("i", current.shouldRemind());
        assertFalse(current.matchesIcons(sdk("ocz", "j", "occ", "g", "b")));
        assertFalse(current.matchesIcons(sdk("ocz", "j", "ocj", "g", "c")));
        assertFalse(current.matchesIcons(sdk("ocz", "j", "ocj", "f", "b")));
    }

    static class Sender {
        public int renamed(int type) { return type; }
        private boolean hidden(long target) { return false; }
        public static boolean factory(int type) { return false; }
        public void first(String id) {}
        public void second(String id) {}
    }

    @Test public void deletionRequiresUniqueMethodsAndExactAccess() throws Exception {
        assertEquals("renamed", HealthNotificationRemovalBridge.requireUnique(
                Sender.class, Modifier.PUBLIC, int.class, int.class).getName());
        assertThrows(NoSuchMethodException.class, () -> HealthNotificationRemovalBridge.requireUnique(
                Sender.class, Modifier.PUBLIC, boolean.class, long.class));
        assertThrows(NoSuchMethodException.class, () -> HealthNotificationRemovalBridge.requireUnique(
                Sender.class, Modifier.PUBLIC, boolean.class, int.class));
        assertThrows(NoSuchMethodException.class, () -> HealthNotificationRemovalBridge.requireUnique(
                Sender.class, Modifier.PUBLIC, void.class, String.class));
    }

    private static HealthSymbolResolver.Symbols sdk(String sender, String reminder, String icons,
                                                     String cloud, String single) {
        return HealthSymbolResolver.Symbols.fromCache(Map.of(
                "notifySendDataClass", sender, "notifyReminderMethod", reminder,
                "iconPushMgrClass", icons, "iconCloudListMethod", cloud, "iconSendSingleMethod", single));
    }

    private void check(File apk, String sender, String icons) throws Exception {
        try (ZipFile zip = new ZipFile(apk)) {
            for (String dex : new String[]{"classes2.dex", "classes11.dex"}) {
                try (var input = new BufferedInputStream(zip.getInputStream(zip.getEntry(dex)))) {
                    for (ClassDef type : DexBackedDexFile.fromInputStream(null, input).getClasses()) {
                        classes.put(type.getType(), type);
                    }
                }
            }
        }
        var icon = HealthSymbolResolver.inspectIconClass(classes.get(type(icons)));
        assertNotNull(icon);
        var sdk = sdk(sender, "j", icon.owner(), icon.cloud(), icon.send());
        var names = HealthWechatSymbols.resolve(sdk);
        assertNotNull(names);
        assertTrue(names.matchesIcons(sdk));
        String owner = type(sender);
        var reminder = require(owner, "j", "(I" + BUNDLE + ")" + STRING, 2);
        assertTrue(reminder.refs().contains("data_extra_reminder_status"));
        assertTrue(require(PROVIDER, names.master(), "()Z", 9)
                .refs().containsAll(List.of("NotificationFlags", "authorized", "getNotificationStatus cursor is null")));
        assertTrue(require(PROVIDER, names.appEnabled(), "(" + STRING + ")Z", 9)
                .refs().containsAll(List.of("NotificationList", "name", "isAppSubSwitchPushEnable cursor is null")));
        String policy = type(names.collaborate());
        assertTrue(reminder.refs().contains(require(policy, names.collaborateGetter(), "()" + policy, 9).symbol()));
        assertTrue(reminder.refs().contains(require(policy, names.shouldRemind(), "()Z", 1).symbol()));
        assertTrue(require(policy, names.shouldRemind(), "()Z", 1).refs().containsAll(List.of(
                "Landroid/app/KeyguardManager;->inKeyguardRestrictedInputMode()Z",
                "Landroid/os/PowerManager;->isInteractive()Z")));
        var switches = names.switches();
        String manager = type(switches.owner());
        require(manager, switches.getter(), "()" + manager, 9);
        assertTrue(require(manager, switches.supported(), "()Z", 2).refs().contains("#161"));
        assertTrue(require(manager, switches.sync(), "(I)V", 1).refs().contains("sendAllSubSwitchStatusToDevice enter type:"));
        verifyIcons(names, owner);
        verifySendAndDelete(names, owner);
    }

    private void verifyIcons(HealthWechatSymbols names, String sender) {
        var info = names.info();
        var icons = names.icons();
        var codec = names.codec();
        String model = type(info.owner()), manager = type(icons.owner()), util = type(info.util());
        require(model, "<init>", "()V", 1);
        require(model, "e", "(" + STRING + ")V", 1);
        require(model, info.setVersion(), "(" + STRING + ")V", 1);
        require(model, info.setName(), "(" + STRING + ")V", 1);
        require(model, info.setKind(), "(I)V", 1);
        var lookup = require(util, info.lookup(), "(" + STRING + ")" + model, 9);
        // Observe the native installed-app setter sequence (package, version, label, kind).
        List<String> setters = lookup.refs().stream().filter(s -> s.startsWith(model + "->") && s.endsWith(")V")
                && !s.contains("<init>")).limit(4).toList();
        assertEquals(List.of(model + "->e(" + STRING + ")V", model + "->" + info.setVersion() + "(" + STRING + ")V",
                model + "->" + info.setName() + "(" + STRING + ")V", model + "->" + info.setKind() + "(I)V"), setters);
        require(manager, icons.getter(), "()" + manager, 9);
        assertTrue(require(manager, icons.modern(), "()Z", 1).refs().contains("#77"));
        assertTrue(require(manager, "o", "()Z", 2).refs().contains("#17"));
        assertTrue(require(manager, icons.enqueue(), "(Ljava/util/List;)V", 2).refs().contains(manager + "->q()V"));
        assertTrue(require(manager, "q", "()V", 2).refs().contains(util + "->" + info.lookup() + "(" + STRING + ")" + model));
        require(util, "c", "(" + STRING + ")" + DRAWABLE, 9);
        assertTrue(require(manager, icons.reply(), "(Lorg/json/JSONObject;)V", 1).refs().containsAll(List.of(
                "iconWidth", "iconHeight", util + "->c(" + STRING + ")" + DRAWABLE)));
        require(manager, "d", "(" + STRING.repeat(3) + "[B)V", 2);
        require(type(codec.encoder()), codec.encode(), "(" + STRING + DRAWABLE + ")[B", 9);
        assertTrue(require(type(codec.linkPolicy()), codec.linkSupported(), "()Z", 9).refs().contains("#194"));
        assertTrue(require(sender, "i", "(" + BUNDLE + ")" + STRING, 2).refs().containsAll(List.of(
                "pingList", type(codec.linkPolicy()) + "->" + codec.linkSupported() + "()Z")));
    }

    private void verifySendAndDelete(HealthWechatSymbols names, String owner) {
        String message = "(" + BUNDLE + "ZZ)V";
        assertTrue(require(RECEIVER, names.nativePush(), "(Landroid/content/Intent;)V", 2)
                .refs().contains(RECEIVER + "->a" + message));
        var push = require(RECEIVER, "a", message, 2);
        var delete = require(RECEIVER, null, "(Ljava/util/List;Landroid/content/Intent;)V", 2);
        var factory = require(owner, null, "(Landroid/content/Context;)" + owner, 9);
        var post = require(owner, null, "(" + BUNDLE + "I" + COMMAND + ")" + COMMAND, 1);
        var command = require(owner, null, "(I)" + COMMAND, 1);
        var identity = require(owner, null, "(" + BUNDLE + COMMAND + ")" + COMMAND, 1);
        var send = require(owner, null, "(" + COMMAND + "I)Z", 1);
        var nativeSend = require(owner, null, "(I" + COMMAND + INFO + ")Z", 2);
        assertTrue(push.refs().containsAll(List.of(factory.symbol(), post.symbol(), send.symbol())));
        assertTrue(delete.refs().containsAll(List.of(factory.symbol(), command.symbol(), identity.symbol(), send.symbol())));
        assertTrue(post.refs().contains(owner + "->j(I" + BUNDLE + ")" + STRING));
        assertTrue(command.refs().containsAll(List.of("#6", "deleteMessageToTlv command:")));
        assertTrue(identity.refs().contains("deleteMessageExtendToHex command:"));
        assertTrue(send.refs().contains(nativeSend.symbol()));
        assertTrue(nativeSend.refs().stream().anyMatch(s -> s.endsWith("HwDeviceMgrInterface;->sendDeviceData(" + COMMAND + ")V")));
    }

    private static String type(String name) { return "L" + name + ";"; }

    private record Body(String symbol, List<String> refs) {}

    private Body require(String owner, String name, String descriptor, int access) {
        ClassDef type = classes.get(owner);
        assertNotNull(owner, type);
        Method match = null;
        for (Method method : type.getMethods()) {
            if (name != null && !name.equals(method.getName())) continue;
            if (!method.toString().endsWith(descriptor)) continue;
            assertNull(owner + descriptor, match);
            match = method;
        }
        String id = owner + "->" + name + descriptor;
        assertNotNull(id, match);
        assertEquals(id, access, match.getAccessFlags() & 15);
        assertNotNull(id, match.getImplementation());
        List<String> refs = new ArrayList<>();
        for (var ins : match.getImplementation().getInstructions()) {
            if (ins instanceof ReferenceInstruction ref) refs.add(ref.getReference().toString().trim());
            if (ins instanceof NarrowLiteralInstruction n) refs.add("#" + n.getNarrowLiteral());
        }
        return new Body(match.toString(), refs);
    }
}
