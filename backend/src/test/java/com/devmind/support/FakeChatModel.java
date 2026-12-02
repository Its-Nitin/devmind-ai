package com.devmind.support;

import com.devmind.ai.Usage;
import com.devmind.ai.internal.chat.ChatModelClient;
import com.devmind.ai.internal.chat.ChatModelException;
import java.util.List;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Supplier;

/**
 * The only chat model in tests (AI-11): each call takes the next scripted step (a reply, a timeout or a failure) and
 * records the request. A call with nothing scripted fails the test. Shared by the whole test context, so integration
 * tests {@link #reset()} it first.
 */
public final class FakeChatModel implements ChatModelClient {

    public static final String PROVIDER = "fake";
    public static final String MODEL = "fake-chat";

    /** Usage reported for every scripted reply unless the test gives its own. */
    public static final Usage DEFAULT_USAGE = new Usage(120, 30);

    private final Queue<Supplier<Completion>> script = new ConcurrentLinkedQueue<>();
    private final List<Request> requests = new CopyOnWriteArrayList<>();

    @Override
    public String provider() {
        return PROVIDER;
    }

    @Override
    public String model() {
        return MODEL;
    }

    @Override
    public Completion complete(Request request) {
        requests.add(request);
        Supplier<Completion> step = script.poll();
        if (step == null) {
            throw new IllegalStateException("FakeChatModel got a call with no scripted reply");
        }
        return step.get();
    }

    /** Scripts one reply per content, in order, each with {@link #DEFAULT_USAGE}. */
    public FakeChatModel replies(String... contents) {
        for (String content : contents) {
            reply(content, DEFAULT_USAGE, "stop");
        }
        return this;
    }

    /** Scripts one reply. */
    public FakeChatModel reply(String content, Usage usage, String finishReason) {
        script.add(() -> new Completion(content, usage, MODEL, finishReason));
        return this;
    }

    /** Scripts a timeout, which the pipeline may retry once. */
    public FakeChatModel timesOut() {
        return fails(new ChatModelException(ChatModelException.Kind.TIMEOUT, true, "The chat model timed out."));
    }

    /** Scripts a failure. */
    public FakeChatModel fails(ChatModelException failure) {
        script.add(() -> {
            throw failure;
        });
        return this;
    }

    /** Requests received so far, in order. */
    public List<Request> requests() {
        return List.copyOf(requests);
    }

    /** Forgets the script and the recorded requests. */
    public void reset() {
        script.clear();
        requests.clear();
    }
}
