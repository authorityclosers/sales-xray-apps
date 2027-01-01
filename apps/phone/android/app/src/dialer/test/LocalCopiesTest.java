package com.authorityclosers.salesxray;

import static org.junit.Assert.*;
import java.io.*;
import java.util.*;
import org.json.JSONObject;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class LocalCopiesTest {
    @Rule public TemporaryFolder folder = new TemporaryFolder();
    private static final String SOURCE = "file:///files/shared/sample.m4a";

    private JSONObject describe(Map<String, ?> jobs) {
        return LocalCopies.describe("sample.m4a", SOURCE, 100, jobs);
    }

    @Test public void exactReceiptOnly() throws Exception {
        JSONObject job = new JSONObject().put("source", SOURCE).put("identity", "team:seller")
            .put("stamp", 200).put("number", "private").put("shared", true);
        for (String state : new String[]{"waiting","uploading","held","cancelled","unknown","","failed"}) {
            JSONObject row = describe(Collections.singletonMap("job:a", job.put("state", state).toString()));
            assertEquals(state, 3, row.length());
            assertEquals("sample.m4a", row.getString("name"));
            assertEquals("team:seller", row.getString("identity"));
            assertEquals(200, row.getLong("at"));
        }
        for (String state : new String[]{"analysing","report_ready","received"}) {
            String receipt = job.put("state", state).toString();
            assertNull(describe(Collections.singletonMap("job:a", receipt)));
            assertNotNull(describe(Collections.singletonMap("notJob", receipt)));
            assertNotNull(describe(Collections.singletonMap("job:a", receipt.replace("shared", "other"))));
            Map<String, String> both = new HashMap<>();
            both.put("job:a", receipt);
            both.put("job:b", job.put("state", "waiting").toString());
            assertNotNull(describe(both));
        }
        for (Map<String, ?> jobs : Arrays.<Map<String, ?>>asList(Collections.emptyMap(), Collections.singletonMap("job:a", "{"),
                Collections.singletonMap("job:b", false))) {
            JSONObject row = describe(jobs);
            assertEquals("", row.getString("identity"));
            assertEquals(100, row.getLong("at"));
        }
    }

    @Test public void earlierReceiptAndDisplayName() throws Exception {
        JSONObject job = new JSONObject().put("source", SOURCE).put("identity", "team:a")
            .put("state", "held").put("leadName", "Example").put("stamp", 200);
        assertEquals("Example", describe(Collections.singletonMap("job:a", job.toString())).getString("lead"));
        assertNull(describe(Collections.singletonMap("job:a", job.put("uploadedAt", 123).toString())));
        job.remove("uploadedAt");
        job.remove("identity");
        JSONObject locked = describe(Collections.singletonMap("job:a", job.toString()));
        assertFalse(locked.has("lead"));
        assertEquals(100, locked.getLong("at"));
    }

    @Test public void folderJobsBelongOnlyToTheirSeller() throws Exception {
        JSONObject job = new JSONObject().put("source", "media:fixture");
        for (String seller : new String[]{"a","ab"}) {
            job.put("identity", "team:" + seller);
            for (String state : new String[]{"waiting","uploading","held"})
                assertEquals(seller, LocalCopies.folderOwner(job.put("state", state)));
            assertEquals("", LocalCopies.folderOwner(job.put("state", "cancelled")));
            assertEquals("", LocalCopies.folderOwner(job.put("state", "held").put("uploadedAt", 1)));
            assertEquals("", LocalCopies.folderOwner(job.put("uploadedAt", 0).put("shared", true)));
            job.remove("shared");
        }
    }

    @Test public void conflictingOwnersKeepOneUnassignedCopy() throws Exception {
        Map<String, String> jobs = new LinkedHashMap<>();
        for (String state : new String[]{"waiting", "received"}) {
            for (String first : new String[]{"team:a", "team:b"}) {
                JSONObject job = new JSONObject().put("source", SOURCE).put("state", state);
                jobs.put("job:1", job.put("identity", first).toString());
                jobs.put("job:2", job.put("identity", first.equals("team:a") ? "team:b" : "team:a").toString());
                jobs.put("job:3", job.put("identity", first).toString());
                assertEquals("", describe(jobs).getString("identity"));
            }
        }
    }

    @Test public void mustCloseAndReadBackBeforeRemoval() throws Exception {
        File source = folder.newFile();
        try (FileOutputStream out = new FileOutputStream(source)) { out.write(new byte[]{1,2,3,4}); }
        for (String step : new String[]{"half","close","short","unavailable","ok"}) {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            boolean[] discarded = {false};
            LocalCopies.Document target = new LocalCopies.Document() {
                boolean closed;
                public void discard() throws IOException {
                    discarded[0] = true;
                    if (step.equals("half")) throw new IOException("cannot remove");
                }
                public OutputStream open() {
                    if (step.equals("unavailable")) return null;
                    return new OutputStream() {
                        public void write(int b) throws IOException {
                            if (step.equals("half") && bytes.size() == 2) throw new IOException();
                            bytes.write(b);
                        }
                        public void close() throws IOException {
                            if (step.equals("close")) throw new IOException();
                            closed = true;
                        }
                    };
                }
                public InputStream reopen() {
                    assertTrue(closed);
                    return new ByteArrayInputStream(step.equals("short") ? new byte[3] : bytes.toByteArray());
                }
            };
            try {
                LocalCopies.copy(source, target);
                assertEquals("ok", step);
                assertArrayEquals(new byte[]{1,2,3,4}, bytes.toByteArray());
            } catch (IOException error) {
                assertNotEquals("ok", step);
            }
            assertEquals(!step.equals("ok"), discarded[0]);
            assertEquals(4, source.length());
        }
    }
}
