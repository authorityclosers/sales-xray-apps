package com.authorityclosers.salesxray;

import static org.junit.Assert.*;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import org.junit.Test;

public class PhoneRepliesTest {
    @Test public void aReloadOfTheSameUrlRetiresOnlyThePreviousPagesReplies() {
        List<String> sent = new ArrayList<>();
        PhoneBridge.Replies replies = new PhoneBridge.Replies(Runnable::run);
        Consumer<String> first = replies.bind(sent::add);
        first.accept("ready");
        assertEquals("ready", sent.get(0));
        replies.navigate();
        Consumer<String> second = replies.bind(sent::add);
        first.accept("late sign-in");
        second.accept("error");
        assertEquals(java.util.Arrays.asList("ready", "error"), sent);
        replies.close();
        second.accept("late permission");
        replies.bind(sent::add).accept("after destroy");
        assertEquals(2, sent.size());
    }

    @Test public void checkTheDocumentWhenTheUiThreadActuallySends() {
        List<Runnable> queue = new ArrayList<>();
        PhoneBridge.Replies replies = new PhoneBridge.Replies(queue::add);
        replies.bind(text -> fail("stale proxy")).accept("async result");
        replies.navigate();
        queue.remove(0).run();
    }

    @Test public void destroyingActivityDropsAlreadyQueuedResultsWithoutNavigation() {
        List<Runnable> queue = new ArrayList<>();
        List<String> sent = new ArrayList<>();
        PhoneBridge.Replies replies = new PhoneBridge.Replies(queue::add);
        Consumer<String> page = replies.bind(sent::add);
        page.accept("ready");
        queue.remove(0).run();
        page.accept("sign-in result");
        replies.close();
        queue.remove(0).run();
        assertEquals(java.util.Collections.singletonList("ready"), sent);
    }
}
