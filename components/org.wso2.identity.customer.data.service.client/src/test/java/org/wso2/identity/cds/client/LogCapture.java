/*
 * Copyright (c) 2026, Choreo Labs LLC. (https://choreolabs.com).
 *
 * Choreo Labs licenses this file to you under the Apache License,
 * Version 2.0 (the "License"); you may not use this file except
 * in compliance with the License.
 * You may obtain a copy of the License at
 *
 * http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing,
 * software distributed under the License is distributed on an
 * "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY
 * KIND, either express or implied.  See the License for the
 * specific language governing permissions and limitations
 * under the License.
 */

package org.wso2.identity.cds.client;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * Captures what a call logs. The logger of the tests writes to the standard output, one entry per line, as
 * "[logger] LEVEL : message", with the stack trace of an exception on the lines after it.
 */
final class LogCapture {

    // The first line of a stack trace: the class of the exception, such as java.net.ConnectException: ...
    private static final String EXCEPTION_LINE = "^[a-z]+(\\.[a-z0-9]+)+\\.[A-Z]\\w*(Exception|Error).*";

    private LogCapture() {

    }

    /**
     * Run a call and return what it wrote to the standard output, while still writing it there.
     */
    static String of(Runnable call) {

        PrintStream original = System.out;
        ByteArrayOutputStream captured = new ByteArrayOutputStream();
        System.setOut(new PrintStream(new TeeOutputStream(original, captured), true));
        try {
            call.run();
        } finally {
            System.out.flush();
            System.setOut(original);
        }
        return new String(captured.toByteArray(), StandardCharsets.UTF_8);
    }

    static List<String> linesWith(String output, String part) {

        List<String> lines = new ArrayList<>();
        for (String line : output.split("\\R")) {
            if (line.contains(part)) {
                lines.add(line);
            }
        }
        return lines;
    }

    static List<String> linesOf(String output, Class<?> logger) {

        return linesWith(output, "[" + logger.getName() + "]");
    }

    /**
     * Whether the log entry on the line is followed by the lines of a stack trace, which belong to the same entry.
     */
    static boolean isFollowedByAStackTrace(String output, String line) {

        String[] lines = output.split("\\R");
        for (int i = 0; i < lines.length - 1; i++) {
            if (lines[i].equals(line)) {
                String next = lines[i + 1];
                return next.startsWith("\tat ") || next.startsWith("Caused by: ") || next.matches(EXCEPTION_LINE);
            }
        }
        return false;
    }

    private static final class TeeOutputStream extends OutputStream {

        private final OutputStream first;
        private final OutputStream second;

        private TeeOutputStream(OutputStream first, OutputStream second) {

            this.first = first;
            this.second = second;
        }

        @Override
        public void write(int b) throws IOException {

            first.write(b);
            second.write(b);
        }

        @Override
        public void write(byte[] b, int off, int len) throws IOException {

            first.write(b, off, len);
            second.write(b, off, len);
        }

        @Override
        public void flush() throws IOException {

            first.flush();
            second.flush();
        }
    }
}
