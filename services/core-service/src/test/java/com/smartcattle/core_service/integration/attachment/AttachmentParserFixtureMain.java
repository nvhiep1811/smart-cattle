package com.smartcattle.core_service.integration.attachment;

import java.nio.file.Files;
import java.nio.file.Path;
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
                boolean clean=System.getenv().keySet().stream().allMatch(key->Set.of("SYSTEMROOT","TEMP","TMP").contains(key.toUpperCase()));
                System.out.println(clean ? "VALID\timage/png" : "UNAVAILABLE");
            }
            default -> System.out.print("VALID\timage/png\nVALID\tapplication/pdf");
        }
    }
}
