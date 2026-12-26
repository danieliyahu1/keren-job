package com.akatsuki.keren_job.service;

import com.akatsuki.keren_job.opencode.OpenCodeAgentClient;
import com.akatsuki.keren_job.opencode.OpenCodeAgentClient.Form;
import com.akatsuki.keren_job.opencode.OpenCodeAgentClient.Outcome;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.LongSupplier;

/**
 * Runs search turns on one long-lived OpenCode session per browser.
 *
 * <p>Each browser id owns a {@link Conversation} with its own lock, so a search
 * from a second tab waits its turn instead of failing. The conversation lives in
 * memory; after 30 idle minutes the next search starts a fresh OpenCode session.</p>
 */
@Slf4j
@Service
public class OpenCodeService {

    static final String NO_QUESTION = "There is no question to answer.";
    static final long SESSION_TTL_MS = TimeUnit.MINUTES.toMillis(30);

    private final OpenCodeAgentClient agent;
    private final LongSupplier clock;
    private final ConcurrentHashMap<String, Conversation> conversations = new ConcurrentHashMap<>();

    @Autowired
    public OpenCodeService(OpenCodeAgentClient agent) {
        this(agent, System::currentTimeMillis);
    }

    OpenCodeService(OpenCodeAgentClient agent, LongSupplier clock) {
        this.agent = agent;
        this.clock = clock;
    }

    /** Sends the user's text verbatim and waits for the agent's answer or question. */
    public Outcome search(String browserId, String query) {
        if (query == null || query.isBlank()) {
            throw new IllegalArgumentException("query must not be blank");
        }
        Conversation conversation = conversation(browserId);
        conversation.lock.lock();
        try {
            expireIfStale(conversation);
            dismissPendingQuestion(conversation);
            log.info("Sending prompt ({} chars): {}", query.length(), query);
            return runTurn(conversation, true, sessionId -> agent.prompt(sessionId, query));
        } finally {
            conversation.lock.unlock();
        }
    }

    /** The form the agent is waiting on for this browser, or {@code null}. */
    public Form pendingForm(String browserId) {
        Conversation conversation = conversations.get(browserId);
        if (conversation == null) {
            return null;
        }
        conversation.lock.lock();
        try {
            expireIfStale(conversation);
            String formId = conversation.formId;
            if (formId == null || conversation.sessionId == null) {
                return null;
            }
            Form form = agent.form(conversation.sessionId, formId);
            if (form == null) {
                conversation.formId = null;
            }
            return form;
        } finally {
            conversation.lock.unlock();
        }
    }

    /** Replies to the agent's pending form and waits for the next answer or question. */
    public Outcome answer(String browserId, Map<String, Object> values) {
        Conversation conversation = conversations.get(browserId);
        if (conversation == null) {
            throw new UserMessageException(NO_QUESTION);
        }
        conversation.lock.lock();
        try {
            expireIfStale(conversation);
            String formId = conversation.formId;
            if (formId == null) {
                throw new UserMessageException(NO_QUESTION);
            }
            log.info("Sending form reply formId='{}'", formId);
            return runTurn(conversation, false, sessionId -> agent.reply(sessionId, formId, values));
        } finally {
            conversation.lock.unlock();
        }
    }

    private Outcome runTurn(Conversation conversation, boolean newTurn, Turn turn) {
        boolean retried = false;

        while (true) {
            String sessionId = ensureSession(conversation);
            try {
                String baseline = newTurn
                        ? agent.latestAssistantMessageId(sessionId)
                        : conversation.baseline;
                conversation.baseline = baseline;

                turn.execute(sessionId);
                Outcome outcome = agent.await(sessionId, baseline);
                conversation.formId = outcome instanceof Outcome.Question question ? question.form().id() : null;

                log.info("OpenCode turn finished sessionId='{}' outcome={}",
                        sessionId, outcome.getClass().getSimpleName());
                return outcome;
            } catch (OpenCodeAgentClient.SessionNotFoundException e) {
                conversation.sessionId = null;
                conversation.baseline = null;
                conversation.formId = null;
                if (!newTurn) {
                    // The question lived in the vanished session; a fresh session has nothing to answer.
                    throw new UserMessageException(NO_QUESTION);
                }
                if (retried) {
                    throw e;
                }
                retried = true;
                log.warn("OpenCode session '{}' disappeared — recreating it and retrying once", sessionId);
            } finally {
                conversation.lastUsed = clock.getAsLong();
            }
        }
    }

    private String ensureSession(Conversation conversation) {
        if (conversation.sessionId == null) {
            conversation.sessionId = agent.createSession();
        }
        return conversation.sessionId;
    }

    /**
     * Ends an idle conversation before its next use: the old OpenCode session is
     * deleted and everything that belonged to it is cleared, so the next turn
     * starts clean with nothing carried over from the previous session.
     */
    private void expireIfStale(Conversation conversation) {
        boolean stale = conversation.lastUsed != 0
                && clock.getAsLong() - conversation.lastUsed > SESSION_TTL_MS;
        if (!stale) {
            return;
        }
        log.info("OpenCode session '{}' expired — starting a new one", conversation.sessionId);
        if (conversation.sessionId != null) {
            agent.deleteSession(conversation.sessionId);
        }
        conversation.sessionId = null;
        conversation.baseline = null;
        conversation.formId = null;
    }

    /** Ends a browser's conversation: forgets it and deletes its OpenCode session. */
    public void close(String browserId) {
        Conversation conversation = conversations.remove(browserId);
        if (conversation == null) {
            return;
        }
        conversation.lock.lock();
        try {
            if (conversation.sessionId != null) {
                agent.deleteSession(conversation.sessionId);
            }
        } finally {
            conversation.lock.unlock();
        }
    }

    private void dismissPendingQuestion(Conversation conversation) {
        String formId = conversation.formId;
        if (formId == null) {
            return;
        }
        if (conversation.sessionId != null) {
            log.info("Dismissing the pending question formId='{}' for a new search", formId);
            agent.cancelForm(conversation.sessionId, formId);
        }
        conversation.formId = null;
    }

    private Conversation conversation(String browserId) {
        return conversations.computeIfAbsent(browserId, id -> new Conversation());
    }

    /** One browser's agent conversation; every field is guarded by {@link #lock}. */
    private static final class Conversation {
        final ReentrantLock lock = new ReentrantLock(true);
        String sessionId;
        String baseline;
        String formId;
        long lastUsed;
    }

    @FunctionalInterface
    private interface Turn {
        void execute(String sessionId);
    }
}
