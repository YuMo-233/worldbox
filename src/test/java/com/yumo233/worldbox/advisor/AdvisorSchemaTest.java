package com.yumo233.worldbox.advisor;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/** 选拔脚本直接读取生产工具定义，避免维护第二套参数表。 */
class AdvisorSchemaTest {
    @Test void exportModelTools() throws Exception {
        var names = new HashSet<String>();
        var tools = new JsonArray();
        for (var tool : AdvisorTools.all(null)) {
            assertTrue(names.add(tool.name()));
            var fn = new JsonObject();
            fn.addProperty("name", tool.name());
            fn.addProperty("description", tool.description());
            fn.add("parameters", JsonParser.parseString(tool.inputSchemaJson()).getAsJsonObject());
            var wrapper = new JsonObject();
            wrapper.addProperty("type", "function");
            wrapper.add("function", fn);
            tools.add(wrapper);
        }
        assertFalse(names.contains("settle"));
        assertTrue(names.contains("preview_colony"));
        Files.writeString(Path.of("build", "advisor-tools.json"), tools.toString());
    }
}
