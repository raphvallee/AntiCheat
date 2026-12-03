package me.raph.anticheat.server;

/**
 * A question the pipeline asks the server, see {@link ServerView#answer}. The constants live in {@link Answers}.
 *
 * @param id          stable id written in traces; never reuse one
 * @param name        for logs and dumps
 * @param type        type of the answer
 * @param hasArgument whether the question is asked about something (an attribute key, an entity id), which is
 *                    recorded too, so a replay can tell it is asked the same question
 */
public record Answer<T>(int id, String name, Class<T> type, boolean hasArgument) {

    @Override
    public String toString() {
        return name;
    }
}
