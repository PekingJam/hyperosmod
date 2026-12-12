package com.hyperosmod.xposed;

import android.system.Os;
import android.system.OsConstants;
import android.system.StructTimeval;

import java.io.FileDescriptor;
import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.net.SocketAddress;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.concurrent.atomic.AtomicInteger;

import io.github.libxposed.api.XposedInterface;

/**
 * 把 VPN 的 tun 接口在内核层改成「像物理网卡」的名字。
 *
 * <p>这一步是特权增强里唯一没法靠改写 system_server 返回值解决的问题：
 * {@code java.net.NetworkInterface} 枚举读的是内核，任何进程（包括没进 LSPosed 作用域的
 * 应用）都直接看到真实接口名。sing-box-for-android 的做法是在 {@code Vpn#jniGetName}
 * 之后用 netlink 真正重命名接口，框架和应用随后拿到的都是新名字——这里采用同样的思路，
 * 因此不需要把目标应用逐个加进作用域。</p>
 *
 * <p>重命名走 {@code RTM_NEWLINK + IFLA_IFNAME}。接口还在 up 状态时内核会返回 EBUSY，
 * 这时按「down → rename → up」重试一次（和 iproute2 的行为一致）。任何一步失败都保持原
 * 名字返回，VPN 本身不受影响。</p>
 */
final class VpnInterfaceRename {
    private static final int MAX_NAME_LEN = 15;       // IFNAMSIZ - 1
    private static final int MAX_SUFFIX = 9;
    private static final int NLMSG_HEADER_LEN = 16;
    private static final int IFINFO_MSG_LEN = 16;
    private static final int NLA_HEADER_LEN = 4;
    private static final int RTM_NEWLINK = 16;
    private static final int IFLA_IFNAME = 3;
    private static final int NLM_F_REQUEST = 0x1;
    private static final int NLM_F_ACK = 0x4;
    private static final int NLMSG_ERROR = 2;
    private static final int IFF_UP = 0x1;

    private static volatile Constructor<?> netlinkAddressCtor;
    private static final AtomicInteger SEQUENCE = new AtomicInteger(1);

    private final XposedInterface xposed;
    private final ClassLoader classLoader;

    VpnInterfaceRename(XposedInterface xposed, ClassLoader classLoader) {
        this.xposed = xposed;
        this.classLoader = classLoader;
    }

    void install() {
        Class<?> vpn = Reflect.findClass(classLoader, "com.android.server.connectivity.Vpn");
        if (vpn == null) {
            try {
                vpn = Class.forName("com.android.server.connectivity.Vpn");
            } catch (Throwable ignored) {
                vpn = null;
            }
        }
        if (vpn == null) {
            Logs.w("privilege: Vpn class not found; kernel interface rename disabled", null);
            return;
        }
        Method getName = null;
        for (Method method : vpn.getDeclaredMethods()) {
            if ("jniGetName".equals(method.getName()) && method.getParameterCount() == 1
                    && method.getParameterTypes()[0] == int.class) {
                getName = method;
                break;
            }
        }
        if (getName == null) {
            Logs.w("privilege: Vpn#jniGetName(int) not found; kernel interface rename disabled", null);
            return;
        }
        try {
            getName.setAccessible(true);
            xposed.hook(getName).intercept(chain -> {
                Object result = chain.proceed();
                if (!(result instanceof String)) {
                    return result;
                }
                String name = (String) result;
                if (!PrivilegeState.isActive() || !PrivilegeState.renameEnabled()
                        || !PrivilegeState.isVpnInterface(name)) {
                    return name;
                }
                String renamed = rename(name);
                return renamed == null ? name : renamed;
            });
            Logs.i("privilege: hooked Vpn#jniGetName for kernel interface rename");
        } catch (Throwable t) {
            Logs.w("privilege: hook Vpn#jniGetName failed", t);
        }
    }

    /** 返回新名字；失败返回 null，调用方保持原名。 */
    private String rename(String oldName) {
        int index = Os.if_nametoindex(oldName);
        if (index <= 0) {
            Logs.w("privilege: interface " + oldName + " not found for rename", null);
            return null;
        }
        String target = freeName(PrivilegeState.fakeInterfaceName(oldName));
        if (target == null) {
            return null;
        }
        if (target.equals(oldName)) {
            return oldName;
        }
        if (!applyRename(index, target)) {
            Logs.w("privilege: rename " + oldName + " -> " + target + " failed", null);
            return null;
        }
        Logs.i("privilege: interface renamed " + oldName + " -> " + target);
        return target;
    }

    /** 候选名被占用时依次尝试尾号 1-9；超过 15 字节的接口名内核会拒绝。 */
    private String freeName(String candidate) {
        String base = candidate.length() > MAX_NAME_LEN
                ? candidate.substring(0, MAX_NAME_LEN) : candidate;
        if (Os.if_nametoindex(base) == 0) {
            return base;
        }
        for (int i = 1; i <= MAX_SUFFIX; i++) {
            String next = base.length() >= MAX_NAME_LEN
                    ? base.substring(0, MAX_NAME_LEN - 1) + i : base + i;
            if (Os.if_nametoindex(next) == 0) {
                return next;
            }
        }
        return null;
    }

    /** 先直接改名；EBUSY 时按 down → rename → up 重试。 */
    private boolean applyRename(int index, String newName) {
        FileDescriptor fd = null;
        try {
            fd = openNetlink();
            int first = send(fd, linkMessage(index, newName, 0, 0), OsConstants.EBUSY);
            if (first == 0) {
                return true;
            }
            if (first != OsConstants.EBUSY) {
                Logs.w("privilege: netlink rename errno=" + first, null);
                return false;
            }
            if (send(fd, linkMessage(index, null, 0, IFF_UP), null) != 0) {
                return false;
            }
            if (send(fd, linkMessage(index, newName, 0, 0), null) != 0) {
                return false;
            }
            int back = send(fd, linkMessage(index, null, IFF_UP, IFF_UP), null);
            if (back != 0) {
                Logs.w("privilege: restore interface up failed errno=" + back, null);
            }
            return true;
        } catch (Throwable t) {
            Logs.w("privilege: netlink rename exception", t);
            return false;
        } finally {
            if (fd != null) {
                try {
                    Os.close(fd);
                } catch (Throwable ignored) {
                    // 关不掉也不影响结果
                }
            }
        }
    }

    private FileDescriptor openNetlink() throws Exception {
        FileDescriptor fd = Os.socket(OsConstants.AF_NETLINK, OsConstants.SOCK_RAW,
                OsConstants.NETLINK_ROUTE);
        Os.setsockoptTimeval(fd, OsConstants.SOL_SOCKET, OsConstants.SO_RCVTIMEO,
                StructTimeval.fromMillis(300));
        Os.connect(fd, netlinkAddress());
        return fd;
    }

    private static SocketAddress netlinkAddress() throws Exception {
        Constructor<?> ctor = netlinkAddressCtor;
        if (ctor == null) {
            Class<?> type = Class.forName("android.system.NetlinkSocketAddress");
            ctor = type.getConstructor(int.class, int.class);
            ctor.setAccessible(true);
            netlinkAddressCtor = ctor;
        }
        return (SocketAddress) ctor.newInstance(0, 0);
    }

    /**
     * 组一条 {@code RTM_NEWLINK}：ifName 为 null 时只带 flags/change（用来 down/up），
     * 否则追加 IFLA_IFNAME 属性。
     */
    private static byte[] linkMessage(int index, String ifName, int flags, int change) {
        byte[] nameBytes = ifName == null ? null : (ifName + "\0").getBytes(
                java.nio.charset.StandardCharsets.US_ASCII);
        int attrLength = nameBytes == null ? 0 : NLA_HEADER_LEN + nameBytes.length;
        int attrAligned = align(attrLength);
        int total = NLMSG_HEADER_LEN + IFINFO_MSG_LEN + attrAligned;

        ByteBuffer buffer = ByteBuffer.allocate(total).order(ByteOrder.nativeOrder());
        buffer.putInt(total);
        buffer.putShort((short) RTM_NEWLINK);
        buffer.putShort((short) (NLM_F_REQUEST | NLM_F_ACK));
        buffer.putInt(SEQUENCE.getAndIncrement());
        buffer.putInt(Os.getpid());
        buffer.put((byte) OsConstants.AF_UNSPEC);
        buffer.put((byte) 0);
        buffer.putShort((short) 0);
        buffer.putInt(index);
        buffer.putInt(flags);
        buffer.putInt(change);
        if (nameBytes != null) {
            buffer.putShort((short) attrLength);
            buffer.putShort((short) IFLA_IFNAME);
            buffer.put(nameBytes);
            for (int i = attrAligned - attrLength; i > 0; i--) {
                buffer.put((byte) 0);
            }
        }
        return buffer.array();
    }

    private static int align(int length) {
        return (length + 3) & ~3;
    }

    /** 返回内核 ack 的 errno（0 表示成功）；suppress 只用来区分「可重试」。 */
    private static int send(FileDescriptor fd, byte[] message, Integer suppress) throws Exception {
        Os.write(fd, message, 0, message.length);
        byte[] reply = new byte[4096];
        int length = Os.read(fd, reply, 0, reply.length);
        if (length < NLMSG_HEADER_LEN) {
            Logs.w("privilege: netlink ack missing", null);
            return -1;
        }
        ByteBuffer ack = ByteBuffer.wrap(reply, 0, length).order(ByteOrder.nativeOrder());
        int payloadLength = ack.getInt();
        int type = ack.getShort() & 0xFFFF;
        ack.getShort();
        ack.getInt();
        ack.getInt();
        if (payloadLength < NLMSG_HEADER_LEN || type != NLMSG_ERROR) {
            return 0;
        }
        int error = ack.getInt();
        int errno = error == 0 ? 0 : -error;
        if (errno != 0 && (suppress == null || suppress != errno)) {
            Logs.w("privilege: netlink errno=" + errno, null);
        }
        return errno;
    }
}
