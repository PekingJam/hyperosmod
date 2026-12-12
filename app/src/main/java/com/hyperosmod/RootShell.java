package com.hyperosmod;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;

/**
 * 以 root 身份执行命令。
 *
 * <p>这是本应用自己起 {@code su -c} 子进程，不经过 hook，所以需要用户在 root 管理器里
 * 给 HyperOS Mod 授权。</p>
 *
 * <p>读输出放在独立线程里、外层再按超时等待：{@code su} 拉起的后台进程有时会继承
 * stdout 管道不释放，直接在主流程里 readLine 会一直卡住，界面就永远停在「忙」的状态。</p>
 */
public final class RootShell {

    /** 执行结果。{@code code == -1} 表示超时，{@code -2} 表示拿不到 root。 */
    public static final class Result {
        public final int code;
        public final String output;

        public Result(int code, String output) {
            this.code = code;
            this.output = output == null ? "" : output;
        }

        public boolean ok() {
            return code == 0;
        }
    }

    private RootShell() {
    }

    /** 是否有可用的 root。用一次 {@code id} 判定，失败即认为没有授权。 */
    public static boolean hasRoot() {
        Result result = exec("id", 8);
        return result.ok() && result.output.contains("uid=0");
    }

    public static Result exec(String command, int timeoutSeconds) {
        Process process = null;
        StringBuilder builder = new StringBuilder();
        try {
            process = new ProcessBuilder("su", "-c", command)
                    .redirectErrorStream(true)
                    .start();
            final Process target = process;
            Thread reader = new Thread(() -> {
                try (BufferedReader stream = new BufferedReader(new InputStreamReader(
                        target.getInputStream(), StandardCharsets.UTF_8))) {
                    String line;
                    while ((line = stream.readLine()) != null) {
                        builder.append(line).append('\n');
                    }
                } catch (Throwable ignored) {
                    // 进程被杀时读线程会抛异常，忽略即可
                }
            }, "rootshell-reader");
            reader.setDaemon(true);
            reader.start();

            try (OutputStream stdin = process.getOutputStream()) {
                // 有些 su 实现会等一个换行才执行，写一个空行更稳。
                stdin.write('\n');
                stdin.flush();
            } catch (Throwable ignored) {
                // 关掉了也无所谓，命令已经在跑
            }

            boolean finished = process.waitFor(timeoutSeconds, TimeUnit.SECONDS);
            // 给读线程一点时间收尾，但绝不无限等它。
            reader.join(2000);
            if (!finished) {
                process.destroyForcibly();
                return new Result(-1, builder + "\n（执行超时，已强制结束）");
            }
            return new Result(process.exitValue(), builder.toString().trim());
        } catch (Throwable t) {
            if (process != null) {
                process.destroyForcibly();
            }
            return new Result(-2, "无法获取 root：" + t.getMessage());
        }
    }
}
