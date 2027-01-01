package com.yumo233.worldbox.advisor;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.MatchResult;
import java.util.regex.Pattern;

/** FunctionGemma 只能选择这张表里的动作与指代。工具调用本身没有授权效力。 */
public record FunctionIntent(String tool, Map<String, String> arguments) {
    static final String CALL_START = "<start_function_call>";
    static final String CALL_END = "<end_function_call>";
    private static final String ESCAPE = "<escape>";
    private static final String TOKEN = "[a-z][a-z_]*";
    private static final Pattern CALL = Pattern.compile(Pattern.quote(CALL_START) + "call:(" + TOKEN
            + ")\\{([^{}]*)}" + Pattern.quote(CALL_END));
    private static final Pattern ARGUMENT = Pattern.compile("(" + TOKEN + "):" + ESCAPE + "(" + TOKEN + ")" + ESCAPE);

    record Field(String name, boolean required, List<String> values) {}
    record Tool(String name, String description, List<Field> fields) {}

    private static final Field CITY_TARGET = field("target", true, "city named_city");
    private static final Field WHEN = field("when", true, "now day troops both");
    private static final String SEQUENCE_ACTIONS = "hunt farm harvest wood ore relief";
    static final List<Tool> TOOLS = List.of(
            tool("query", "查游戏信息或请军师给建议",
                    field("topic", true, "world self priority supply defense city polity mail alliances trend civic hunt colony woodland research mine work"),
                    field("target", false, "city named_city polity named_polity point")),
            tool("clarify", "询问歧义、缺失地点或不支持的命令",
                    field("reason", true, "ambiguous unsupported missing_target")),
            tool("civic", "安排、停止或恢复民生工作",
                    field("action", true, "industry wood ore farm expand_field harvest hunt relief stop_hunt stop_ore stop_wood stop_industry resume_industry hold resume build_mine"),
                    field("target", true, "local city named_city point")),
            tool("policy", "调整城策或发展本地",
                    field("action", true, "muster expand defend develop research population balanced"),
                    field("target", true, "city named_city capital local"), WHEN),
            tool("army", "军队攻打、调动、驻守或撤回",
                    field("action", true, "attack hold move retreat"),
                    field("target", true, "army city named_city polity named_polity"), WHEN),
            tool("diplomacy", "发送外交提议或答复当前信件",
                    field("action", true, "ally vassal peace threat declare_war betray accept reject counter"),
                    field("target", true, "polity named_polity mail")),
            tool("settle", "按指定地点或可达林地开拓",
                    field("target", true, "point woodland auto")),
            tool("revise", "取消或改写当前未完成的命令",
                    field("action", true, "cancel replace")),
            tool("sequence", "按顺序办理两项民生工作",
                    field("first", true, SEQUENCE_ACTIONS), field("second", true, SEQUENCE_ACTIONS),
                    field("target", true, "local city named_city"), field("after", true, "accepted delivered")),
            tool("follow", "继续上一项提议或查看进度",
                    field("action", true, "proceed status")));

    public FunctionIntent {
        arguments = Map.copyOf(arguments);
        if (!valid(tool, arguments)) throw new IllegalArgumentException("未知工具或参数不匹配");
    }

    public String argument(String key) { return arguments.getOrDefault(key, ""); }

    /** 是否提出修改世界的动作。改口和继续由轮次控制单独处理。 */
    public boolean writes() {
        return switch (tool) {
            case "civic", "policy", "army", "diplomacy", "settle", "sequence" -> true;
            default -> false;
        };
    }

    /**
     * 解析推理端保留的完整调用，工具响应起始符由推理端截停。
     * 例如 {@code <start_function_call>call:settle{target:<escape>point<escape>}<end_function_call>}。
     */
    public static Optional<FunctionIntent> parse(String raw) {
        if (raw == null || raw.length() > 1024) return Optional.empty();
        String output = raw.strip();
        String endOfTurn = "<end_of_turn>";
        if (output.endsWith(endOfTurn)) output = output.substring(0, output.length() - endOfTurn.length()).stripTrailing();
        var call = CALL.matcher(output);
        if (!call.matches()) return Optional.empty();
        Map<String, String> args = new LinkedHashMap<>();
        String fields = call.group(2);
        if (!fields.isEmpty()) {
            for (String part : fields.split(",", -1)) {
                var arg = ARGUMENT.matcher(part.strip());
                if (!arg.matches()) return Optional.empty();
                MatchResult match = arg.toMatchResult();
                if (args.putIfAbsent(match.group(1), match.group(2)) != null) return Optional.empty();
            }
        }
        String tool = call.group(1);
        return valid(tool, args) ? Optional.of(new FunctionIntent(tool, args)) : Optional.empty();
    }

    private static boolean valid(String name, Map<String, String> args) {
        for (Tool spec : TOOLS) {
            if (!spec.name().equals(name)) continue;
            for (Field field : spec.fields()) {
                String value = args.get(field.name());
                if (value == null ? field.required() : !field.values().contains(value)) return false;
            }
            if (!args.keySet().stream().allMatch(key -> spec.fields().stream().anyMatch(f -> f.name().equals(key)))) {
                return false;
            }
            String target = args.getOrDefault("target", "");
            String action = args.getOrDefault("action", "");
            return switch (name) {
                case "query" -> validQuery(args.get("topic"), target);
                case "civic" -> !action.equals("build_mine") || target.equals("point");
                case "sequence" -> validSequence(args.get("first"), args.get("second"), args.get("after"));
                case "army" -> switch (action) {
                    case "attack" -> !target.equals("army");
                    case "move" -> CITY_TARGET.values().contains(target);
                    default -> target.equals("army");
                };
                case "diplomacy" -> Set.of("accept", "reject", "counter").contains(action) == target.equals("mail");
                default -> true;
            };
        }
        return false;
    }

    private static boolean validQuery(String topic, String target) {
        return switch (topic) {
            case "city" -> CITY_TARGET.values().contains(target);
            case "polity" -> Set.of("polity", "named_polity").contains(target);
            case "mine" -> target.isEmpty() || CITY_TARGET.values().contains(target) || target.equals("point");
            case "supply", "defense", "trend", "civic", "hunt", "colony", "research", "work" ->
                    target.isEmpty() || CITY_TARGET.values().contains(target);
            default -> target.isEmpty();
        };
    }

    private static boolean validSequence(String first, String second, String after) {
        return !first.equals(second) && (after.equals("accepted")
                || first.equals("hunt") && (second.equals("farm") || second.equals("harvest")));
    }

    private static Field field(String key, boolean required, String values) {
        return new Field(key, required, List.of(values.split(" ")));
    }

    private static Tool tool(String name, String description, Field... fields) {
        return new Tool(name, description, List.of(fields));
    }
}
