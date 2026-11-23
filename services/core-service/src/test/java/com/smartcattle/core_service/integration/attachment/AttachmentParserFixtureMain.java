package com.smartcattle.core_service.integration.attachment;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** Controlled child behaviors only; never included in the production helper. */
public final class AttachmentParserFixtureMain {
    public static void main(String[] args) throws Exception {
        String[] fixture=Files.readString(Path.of(args[0])).split("\\n");
        Files.writeString(Path.of(fixture[1]),Long.toString(ProcessHandle.current().pid()));
        switch(fixture[0]) {
            case "hang" -> Thread.sleep(60_000);
            case "noise" -> System.out.print("x".repeat(8193));
            case "exit" -> System.exit(2);
            case "oom" -> { byte[] huge=new byte[1024*1024*1024]; System.out.print(huge.length); }
            case "environment" -> {
                boolean clean=cleanEnvironment(System.getenv(), Path.of(System.getProperty("java.home")));
                System.out.println(clean ? "VALID\timage/png" : "UNAVAILABLE");
            }
            default -> System.out.print("VALID\timage/png\nVALID\tapplication/pdf");
        }
    }

    static boolean cleanEnvironment(Map<String, String> environment, Path runtime) {
        // The musl JDK launcher re-execs with this exact library path even under `env -i`.
        String launcherPath = runtime.resolve("lib/server") + File.pathSeparator + runtime.resolve("lib")
                + File.pathSeparator + runtime.resolve("../lib");
        return environment.entrySet().stream().allMatch(entry -> {
            String key = entry.getKey().toUpperCase(Locale.ROOT);
            return Set.of("SYSTEMROOT", "TEMP", "TMP").contains(key)
                    || key.equals("LD_LIBRARY_PATH") && launcherPath.equals(entry.getValue());
        });
    }
}
