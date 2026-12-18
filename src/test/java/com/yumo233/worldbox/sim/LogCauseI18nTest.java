package com.yumo233.worldbox.sim;

import com.yumo233.worldbox.sim.internal.CreatureLedger;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;

/**
 * Item 372 修：事件日志不许中英混排 —— 死因一律走语言键，物种名由翻译表给，不许把
 * species.key()（如 wolf）直接拼进中文串。只读源文件文本，不起界面。
 */
class LogCauseI18nTest {
    private static final Path LANG = Path.of("src/main/resources/assets/worldbox/lang");
    private static final String[] KEYS = {
        "worldbox.log.cause.eaten_by.sheep",
        "worldbox.log.cause.eaten_by.wolf",
        "worldbox.log.cause.eaten_by.bandit",
        "worldbox.log.cause.soldier",
        "worldbox.log.cause.garrison",
        "worldbox.log.cause.debug"
    };

    private static String read(Path path) throws IOException {
        return Files.readString(path, StandardCharsets.UTF_8);
    }

    @Test
    void 死因语言键中英两套都有() throws IOException {
        for (String file : new String[] {"zh_cn.json", "en_us.json"}) {
            String json = read(LANG.resolve(file));
            for (String key : KEYS) {
                assertTrue(json.contains("\"" + key + "\""), file + " 缺键 " + key);
            }
        }
    }

    @Test
    void 物种名不许拼进玩家可见的死因文本() throws IOException {
        String ledger = read(Path.of("src/main/java/com/yumo233/worldbox/sim/internal/CreatureLedger.java"));
        assertFalse(ledger.contains("\"被\" + creature.species.key()"), "物种键又拼进了中文死因");
        // 只看字符串字面量；注释里提到「被士兵打死」不算（注释不是玩家能看到的文本）
        assertFalse(ledger.contains("\"被士兵打死\""), "还有硬编码中文死因");
        assertFalse(ledger.contains("\"被守军打死\""), "还有硬编码中文死因");
        assertTrue(ledger.contains("worldbox.log.cause.eaten_by."), "捕食击杀没走语言键");
        assertTrue(ledger.contains("worldbox.log.cause.soldier"), "士兵击杀没走语言键");
        assertTrue(ledger.contains("worldbox.log.cause.garrison"), "守军击杀没走语言键");
        String commands = read(Path.of("src/main/java/com/yumo233/worldbox/command/WorldBoxCommands.java"));
        assertTrue(commands.contains("worldbox.log.cause.debug"), "调试击杀没走语言键");
    }
}
