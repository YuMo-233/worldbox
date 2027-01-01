package com.yumo233.worldbox.advisor;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import java.util.function.Supplier;

import com.yumo233.worldbox.net.AiActionPayload;
import com.yumo233.worldbox.net.AiActionResultPayload;

/** One connection in one running game. Accessed only on the server thread. */
final class OrderGuard {
    private static final int REQUEST_WINDOW = 512;
    private static final int MAX_PENDING = 64;
    private static final int MAX_TICKETS = 256;
    private static final long TICKET_TICKS = 5 * 60 * 20L;

    private record Receipt(AiActionPayload request, AiActionResultPayload result) {}

    private static final class Ticket {
        final AiActionPayload order;
        final long expires;
        final BooleanSupplier stillCurrent;
        AiActionResultPayload result;
        boolean cancelled;

        Ticket(AiActionPayload order, long expires, BooleanSupplier stillCurrent) {
            this.order = order;
            this.expires = expires;
            this.stillCurrent = stillCurrent;
        }
    }

    private final Map<Integer, Receipt> receipts = new HashMap<>();
    private final Map<String, Ticket> tickets = new LinkedHashMap<>();
    private int highestId = -1;

    AiActionResultPayload once(AiActionPayload request, Supplier<AiActionResultPayload> execute) {
        int id = request.actionId();
        Receipt existing = receipts.get(id);
        if (existing != null) {
            return existing.request().equals(request) ? existing.result()
                    : failure(id, "请求编号已用于其他指令。请重新发送。");
        }
        if (id <= highestId - REQUEST_WINDOW) return failure(id, "这条请求已过期。请重新下令。");
        if (id > highestId) {
            highestId = id;
            receipts.keySet().removeIf(previous -> previous <= highestId - REQUEST_WINDOW);
        }
        // Reserve before executing so even a failed or partial execution cannot be repeated.
        receipts.put(id, new Receipt(request, failure(id, "指令执行结果未知，请先检查现况。")));
        AiActionResultPayload result = execute.get();
        receipts.put(id, new Receipt(request, result));
        return result;
    }

    AiActionResultPayload prepare(AiActionPayload order, long tick, BooleanSupplier stillCurrent) {
        tickets.values().removeIf(ticket -> tick >= ticket.expires);
        if (tickets.values().stream().filter(ticket -> ticket.result == null).count() >= MAX_PENDING) {
            return failure(order.actionId(), "待确认的单子太多，请先处理旧单。");
        }
        if (tickets.size() >= MAX_TICKETS) {
            // At least one ticket is complete, since the pending limit is lower.
            var completed = tickets.values().iterator();
            while (completed.hasNext()) {
                if (completed.next().result != null) {
                    completed.remove();
                    break;
                }
            }
        }
        String token = UUID.randomUUID().toString();
        tickets.put(token, new Ticket(order, tick + TICKET_TICKS, stillCurrent));
        return new AiActionResultPayload(order.actionId(), true, token);
    }

    AiActionResultPayload confirm(int id, String token, long tick,
            Function<AiActionPayload, AiActionResultPayload> execute) {
        Ticket ticket = tickets.get(token);
        if (ticket == null || tick >= ticket.expires) return expired(id);
        if (ticket.result == null) {
            ticket.result = failure(id, "确认单执行结果未知，请先检查现况。");
            ticket.result = ticket.stillCurrent.getAsBoolean()
                    ? execute.apply(new AiActionPayload(id, ticket.order.kind(), ticket.order.args()))
                    : failure(id, "确认单上的目标已有变化，请重新下令。");
        }
        return new AiActionResultPayload(id, ticket.result.ok(), ticket.result.message());
    }

    AiActionResultPayload cancel(int id, String token, long tick) {
        Ticket ticket = tickets.get(token);
        if (ticket == null || tick >= ticket.expires) return expired(id);
        if (ticket.result != null && !ticket.cancelled) return failure(id, "这张确认单已经处理。");
        ticket.cancelled = true;
        ticket.result = failure(id, "这张确认单已撤回。");
        return new AiActionResultPayload(id, true, "已撤回确认单。");
    }

    private static AiActionResultPayload expired(int id) {
        return failure(id, "确认单已过期或不属于当前对局。请重新下令。");
    }

    private static AiActionResultPayload failure(int id, String message) {
        return new AiActionResultPayload(id, false, message);
    }
}
