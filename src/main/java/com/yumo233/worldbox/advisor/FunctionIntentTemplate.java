package com.yumo233.worldbox.advisor;

import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.yumo233.worldbox.advisor.FunctionIntentBinding.Context;
import com.yumo233.worldbox.advisor.FunctionIntentBinding.Named;

/** 渲染 FunctionGemma 的单轮原生提示词。训练与推理共用 toolSchemas 的字段和枚举。 */
public final class FunctionIntentTemplate {
    public static final String DEVELOPER = "You are a model that can do function calling with the following functions";
    private static final String NO_VALUE = "无";
    private static final Set<String> SUGGESTIONS = FunctionIntent.TOOLS.stream()
            .filter(tool -> Set.of("civic", "policy", "army", "diplomacy").contains(tool.name()))
            .flatMap(tool -> tool.fields().stream())
            .filter(field -> field.name().equals("action"))
            .flatMap(field -> field.values().stream()).collect(Collectors.toUnmodifiableSet());
    private static final String ESCAPE = "<escape>";
    private static final String HEADER = "<bos><start_of_turn>developer\n" + DEVELOPER
            + FunctionIntent.TOOLS.stream().map(FunctionIntentTemplate::declaration).collect(Collectors.joining())
            + "<end_of_turn>\n<start_of_turn>user\n";
    private static final String FOOTER = "<end_of_turn>\n<start_of_turn>model\n";

    private FunctionIntentTemplate() {}

    public static String render(String words, Context context) {
        return render(words, context, NO_VALUE);
    }

    public static String render(String words, Context context, String suggestion) {
        return HEADER + userText(words, context, suggestion) + FOOTER;
    }

    public static String userText(String words, Context context) {
        return userText(words, context, NO_VALUE);
    }

    public static String userText(String words, Context context, String suggestion) {
        return "原话：" + plain(words)
                + "\n选中城市：" + id(context.cityId())
                + "\n选中军队：" + id(context.armyId())
                + "\n选中王国：" + id(context.polityId())
                + "\n当前信件：" + id(context.mailId())
                + "\n指定地点：" + (context.point() == null ? NO_VALUE : "(" + context.point().x() + "," + context.point().z() + ")")
                + "\n已知城市：" + names(context.cities())
                + "\n已知王国：" + names(context.polities())
                + "\n当前天数：" + context.currentDay()
                + "\n上轮提议：" + previousSuggestion(suggestion);
    }

    private static String previousSuggestion(String suggestion) {
        return suggestion != null && (suggestion.equals("settle") || SUGGESTIONS.contains(suggestion))
                ? suggestion : NO_VALUE;
    }

    public static JsonArray toolSchemas() {
        var schemas = new JsonArray();
        for (var tool : FunctionIntent.TOOLS) {
            var properties = new JsonObject();
            var required = new JsonArray();
            for (var field : orderedFields(tool)) {
                var definition = new JsonObject();
                definition.addProperty("type", "string");
                var choices = new JsonArray();
                field.values().forEach(choices::add);
                definition.add("enum", choices);
                properties.add(field.name(), definition);
                if (field.required()) required.add(field.name());
            }
            var parameters = new JsonObject();
            parameters.addProperty("type", "object");
            parameters.add("properties", properties);
            parameters.add("required", required);
            var function = new JsonObject();
            function.addProperty("name", tool.name());
            function.addProperty("description", tool.description());
            function.add("parameters", parameters);
            var schema = new JsonObject();
            schema.addProperty("type", "function");
            schema.add("function", function);
            schemas.add(schema);
        }
        return schemas;
    }

    private static String declaration(FunctionIntent.Tool tool) {
        List<FunctionIntent.Field> fields = orderedFields(tool);
        // 原厂模板对未填写的参数说明也输出一对空的 <escape>。
        String properties = fields.stream().map(field -> field.name() + ":{description:" + quoted("") + ",enum:["
                + quotedList(field.values()) + "],type:" + quoted("STRING") + "}").collect(Collectors.joining(","));
        String required = quotedList(fields.stream().filter(FunctionIntent.Field::required)
                .map(FunctionIntent.Field::name).toList());
        return "<start_function_declaration>declaration:" + tool.name() + "{description:" + quoted(tool.description())
                + ",parameters:{properties:{" + properties + "},required:[" + required + "],type:"
                + quoted("OBJECT") + "}}<end_function_declaration>";
    }

    private static List<FunctionIntent.Field> orderedFields(FunctionIntent.Tool tool) {
        return tool.fields().stream().sorted(Comparator.comparing(FunctionIntent.Field::name)).toList();
    }

    private static String quotedList(List<String> values) {
        return values.stream().map(FunctionIntentTemplate::quoted).collect(Collectors.joining(","));
    }

    private static String quoted(String value) { return ESCAPE + value + ESCAPE; }

    private static String id(long id) { return id > 0 ? Long.toString(id) : NO_VALUE; }

    private static String names(List<Named> entries) {
        if (entries.isEmpty()) return NO_VALUE;
        return entries.stream().map(Named::name).map(FunctionIntentTemplate::plain).distinct().collect(Collectors.joining(","));
    }

    // 世界里的名称和玩家原话都是数据，不能生成新的角色标记或事实行。
    private static String plain(String value) {
        return value.replaceAll("[\\p{Cc}\\p{Zl}\\p{Zp}]", " ").replace('<', '＜').replace('>', '＞');
    }
}
