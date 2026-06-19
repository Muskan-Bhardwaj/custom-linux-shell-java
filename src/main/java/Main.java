import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.PipedInputStream;
import java.io.PipedOutputStream;
import java.io.PrintStream;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Scanner;

public class Main {

    // Helper class to store background job metadata
    private static class BackgroundJob {
        int id;
        long pid;
        String command;
        String status;
        Process process;

        BackgroundJob(int id, long pid, String command, String status, Process process) {
            this.id = id;
            this.pid = pid;
            this.command = command;
            this.status = status;
            this.process = process;
        }
    }

    private static File currentDirectory = new File(System.getProperty("user.dir"));
    private static List<BackgroundJob> jobsList = new ArrayList<>();

    // Shared reaping engine used automatically BEFORE each prompt
    private static void automaticPromptReap() {
        int totalJobs = jobsList.size();
        if (totalJobs == 0) return;

        // Step 1: Scan and register all newly terminated jobs
        for (int i = 0; i < totalJobs; i++) {
            BackgroundJob job = jobsList.get(i);
            if (job.status.equals("Running") && !job.process.isAlive()) {
                job.status = "Done";
                if (job.command.endsWith(" &")) {
                    job.command = job.command.substring(0, job.command.length() - 2);
                }
            }
        }

        // Step 2: Print ONLY the completed "Done" tasks right before the prompt
        for (int i = 0; i < totalJobs; i++) {
            BackgroundJob job = jobsList.get(i);
            if (job.status.equals("Done")) {
                char marker = ' ';
                if (i == totalJobs - 1) marker = '+';
                else if (i == totalJobs - 2) marker = '-';

                String formattedStatus = String.format("%-24s", job.status);
                System.out.println("[" + job.id + "]" + marker + "  " + formattedStatus + job.command);
            }
        }

        // Step 3: Purge those printed "Done" tasks from the tracking list
        Iterator<BackgroundJob> iterator = jobsList.iterator();
        while (iterator.hasNext()) {
            BackgroundJob job = iterator.next();
            if (job.status.equals("Done")) {
                iterator.remove();
            }
        }
    }

    private static String findExecutable(String cmd) {
        String pathEnv = System.getenv("PATH");
        if (pathEnv == null) return null;
        String[] dirs = pathEnv.split(File.pathSeparator);
        for (String dir : dirs) {
            File file = new File(dir, cmd);
            if (file.exists() && file.isFile() && file.canExecute()) {
                return file.getAbsolutePath();
            }
        }
        return null;
    }

    private static boolean isBuiltIn(String cmd) {
        return cmd.equals("echo") || cmd.equals("exit") || cmd.equals("type") || cmd.equals("pwd") || cmd.equals("cd") || cmd.equals("jobs");
    }

    private static void executeBuiltIn(List<String> parts, InputStream in, PrintStream out) {
        if (parts.isEmpty()) return;
        String command = parts.get(0);

        if (command.equals("echo")) {
            String output = "";
            if (parts.size() > 1) {
                output = String.join(" ", parts.subList(1, parts.size()));
            }
            out.println(output);
        } 
        else if (command.equals("pwd")) {
            out.println(currentDirectory.getAbsolutePath());
        } 
        else if (command.equals("type")) {
            if (parts.size() < 2) return;
            String cmd = parts.get(1);
            if (isBuiltIn(cmd)) {
                out.println(cmd + " is a shell builtin");
            } else {
                String executable = findExecutable(cmd);
                if (executable != null) {
                    out.println(cmd + " is " + executable);
                } else {
                    out.println(cmd + ": not found");
                }
            }
        }
        else if (command.equals("cd")) {
            if (parts.size() < 2) return;
            String path = parts.get(1);
            File dir;
            if (path.equals("~")) dir = new File(System.getenv("HOME"));
            else if (path.startsWith("/")) dir = new File(path);
            else dir = new File(currentDirectory, path);

            try {
                dir = dir.getCanonicalFile();
                if (dir.exists() && dir.isDirectory()) {
                    currentDirectory = dir;
                } else {
                    System.err.println("cd: " + path + ": No such file or directory");
                }
            } catch (IOException e) {
                System.err.println("cd: " + path + ": No such file or directory");
            }
        }
        else if (command.equals("jobs")) {
            int totalJobs = jobsList.size();
            for (int i = 0; i < totalJobs; i++) {
                BackgroundJob job = jobsList.get(i);
                char marker = ' ';
                if (i == totalJobs - 1) marker = '+';
                else if (i == totalJobs - 2) marker = '-';
                String formattedStatus = String.format("%-24s", job.status);
                out.println("[" + job.id + "]" + marker + "  " + formattedStatus + job.command);
            }
        }
    }

    private static List<String> parseCommand(String input) {
        List<String> tokens = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        boolean inSingleQuotes = false;
        boolean inDoubleQuotes = false;

        for (int i = 0; i < input.length(); i++) {
            char ch = input.charAt(i);
            if (inSingleQuotes) {
                if (ch == '\'') inSingleQuotes = false;
                else current.append(ch);
                continue;
            }
            if (inDoubleQuotes) {
                if (ch == '"') inDoubleQuotes = false;
                else if (ch == '\\') {
                    if (i + 1 < input.length()) {
                        char next = input.charAt(i + 1);
                        if (next == '"' || next == '\\') {
                            current.append(next);
                            i++;
                        } else {
                            current.append('\\').append(next);
                            i++;
                        }
                    } else current.append('\\');
                } else current.append(ch);
                continue;
            }

            if (ch == '\\') {
                if (i + 1 < input.length()) {
                    current.append(input.charAt(i + 1));
                    i++;
                }
            } else if (ch == '\'') inSingleQuotes = true;
            else if (ch == '"') inDoubleQuotes = true;
            else if (ch == '1' && i + 2 < input.length() && input.substring(i, i + 3).equals("1>>")) {
                if (current.length() > 0) { tokens.add(current.toString()); current.setLength(0); }
                tokens.add("1>>"); i += 2;
            } else if (ch == '1' && i + 1 < input.length() && input.charAt(i + 1) == '>') {
                if (current.length() > 0) { tokens.add(current.toString()); current.setLength(0); }
                tokens.add("1>"); i++;
            } else if (ch == '2' && i + 2 < input.length() && input.substring(i, i + 3).equals("2>>")) {
                if (current.length() > 0) { tokens.add(current.toString()); current.setLength(0); }
                tokens.add("2>>"); i += 2;
            } else if (ch == '2' && i + 1 < input.length() && input.charAt(i + 1) == '>') {
                if (current.length() > 0) { tokens.add(current.toString()); current.setLength(0); }
                tokens.add("2>"); i++;
            } else if (ch == '>' && i + 1 < input.length() && input.charAt(i + 1) == '>') {
                if (current.length() > 0) { tokens.add(current.toString()); current.setLength(0); }
                tokens.add(">>"); i++;
            } else if (ch == '>') {
                if (current.length() > 0) { tokens.add(current.toString()); current.setLength(0); }
                tokens.add(">");
            } else if (ch == '|') {
                if (current.length() > 0) { tokens.add(current.toString()); current.setLength(0); }
                tokens.add("|");
            } else if (Character.isWhitespace(ch)) {
                if (current.length() > 0) { tokens.add(current.toString()); current.setLength(0); }
            } else current.append(ch);
        }
        if (current.length() > 0) tokens.add(current.toString());
        return tokens;
    }

    public static void main(String[] args) {
        Scanner sc = new Scanner(System.in);
        boolean skipAutomaticReap = false;

        while (true) {
            if (!skipAutomaticReap) {
                automaticPromptReap();
            }
            skipAutomaticReap = false;

            System.out.print("$ ");
            System.out.flush();

            if (!sc.hasNextLine()) break;
            String input = sc.nextLine();
            List<String> parts = parseCommand(input);

            boolean isBackground = false;
            if (!parts.isEmpty() && parts.get(parts.size() - 1).equals("&")) {
                isBackground = true;
                parts.remove(parts.size() - 1);
            }

            int pipeIndex = parts.indexOf("|");

            if (pipeIndex != -1) {
                List<String> parts1 = new ArrayList<>(parts.subList(0, pipeIndex));
                List<String> parts2 = new ArrayList<>(parts.subList(pipeIndex + 1, parts.size()));
                if (parts1.isEmpty() || parts2.isEmpty()) continue;

                boolean b1Builtin = isBuiltIn(parts1.get(0));
                boolean b2Builtin = isBuiltIn(parts2.get(0));

                if (parts1.get(0).equals("jobs") || parts2.get(0).equals("jobs")) {
                    skipAutomaticReap = true;
                }

                if (!b1Builtin && !b2Builtin) {
                    try {
                        ProcessBuilder pb1 = new ProcessBuilder(parts1);
                        ProcessBuilder pb2 = new ProcessBuilder(parts2);
                        pb1.directory(currentDirectory);
                        pb2.directory(currentDirectory);

                        pb1.redirectInput(ProcessBuilder.Redirect.INHERIT);
                        pb1.redirectError(ProcessBuilder.Redirect.INHERIT);
                        pb2.redirectOutput(ProcessBuilder.Redirect.INHERIT);
                        pb2.redirectError(ProcessBuilder.Redirect.INHERIT);

                        List<Process> processes = ProcessBuilder.startPipeline(List.of(pb1, pb2));

                        if (!isBackground) {
                            for (Process p : processes) {
                                p.waitFor();
                            }
                        } else {
                            Process finalProcess = processes.get(processes.size() - 1);
                            int assignedJobId = 1;
                            if (!jobsList.isEmpty()) {
                                int maxId = 0;
                                for (BackgroundJob job : jobsList) {
                                    if (job.id > maxId) maxId = job.id;
                                }
                                assignedJobId = maxId + 1;
                            }
                            System.out.println("[" + assignedJobId + "] " + finalProcess.pid());
                            String cmdString = String.join(" ", parts) + " &";
                            jobsList.add(new BackgroundJob(assignedJobId, finalProcess.pid(), cmdString, "Running", finalProcess));
                        }
                    } catch (Exception e) {
                        e.printStackTrace();
                    }
                    continue;
                }

                try {
                    PipedOutputStream pipedOut = new PipedOutputStream();
                    PipedInputStream pipedIn = new PipedInputStream(pipedOut);

                    Thread t1;
                    Process p1 = null;

                    if (b1Builtin) {
                        t1 = new Thread(() -> {
                            try (PrintStream out = new PrintStream(pipedOut, true)) {
                                executeBuiltIn(parts1, System.in, out);
                            }
                        });
                        t1.start();
                    } else {
                        ProcessBuilder pb1 = new ProcessBuilder(parts1);
                        pb1.directory(currentDirectory);
                        pb1.redirectInput(ProcessBuilder.Redirect.INHERIT);
                        pb1.redirectError(ProcessBuilder.Redirect.INHERIT);
                        
                        p1 = pb1.start();
                        Process finalP1 = p1;
                        t1 = new Thread(() -> {
                            try (InputStream procIn = finalP1.getInputStream();
                                 OutputStream pipeOut = pipedOut) {
                                byte[] buffer = new byte[1024];
                                int bytesRead;
                                while ((bytesRead = procIn.read(buffer)) != -1) {
                                    pipeOut.write(buffer, 0, bytesRead);
                                    pipeOut.flush();
                                }
                            } catch (IOException ignored) {}
                        });
                        t1.start();
                    }

                    if (b2Builtin) {
                        Thread t2 = new Thread(() -> {
                            executeBuiltIn(parts2, pipedIn, System.out);
                            try { pipedIn.close(); } catch (IOException ignored) {}
                        });
                        t2.start();

                        if (!isBackground) {
                            t1.join();
                            t2.join();
                            if (p1 != null) p1.waitFor();
                        }
                    } else {
                        ProcessBuilder pb2 = new ProcessBuilder(parts2);
                        pb2.directory(currentDirectory);
                        pb2.redirectOutput(ProcessBuilder.Redirect.INHERIT);
                        pb2.redirectError(ProcessBuilder.Redirect.INHERIT);

                        Process p2 = pb2.start();
                        Thread t2 = new Thread(() -> {
                            try (InputStream pipeIn = pipedIn;
                                 OutputStream procOut = p2.getOutputStream()) {
                                byte[] buffer = new byte[1024];
                                int bytesRead;
                                while ((bytesRead = pipeIn.read(buffer)) != -1) {
                                    procOut.write(buffer, 0, bytesRead);
                                    procOut.flush();
                                }
                            } catch (IOException ignored) {}
                        });
                        t2.start();

                        if (!isBackground) {
                            t1.join();
                            t2.join();
                            if (p1 != null) p1.waitFor();
                            p2.waitFor();
                        } else {
                            int assignedJobId = 1;
                            if (!jobsList.isEmpty()) {
                                int maxId = 0;
                                for (BackgroundJob job : jobsList) {
                                    if (job.id > maxId) maxId = job.id;
                                }
                                assignedJobId = maxId + 1;
                            }
                            System.out.println("[" + assignedJobId + "] " + p2.pid());
                            String cmdString = String.join(" ", parts) + " &";
                            jobsList.add(new BackgroundJob(assignedJobId, p2.pid(), cmdString, "Running", p2));
                        }
                    }
                } catch (Exception e) {
                    e.printStackTrace();
                }
                continue;
            }

            // --- STANDARD SINGLE COMMAND EXECUTION PATH ---
            String redirectStdoutFile = null;
            String redirectStderrFile = null;
            boolean appendStdout = false;
            boolean appendStderr = false;

            for (int i = 0; i < parts.size(); i++) {
                String token = parts.get(i);
                if (token.equals(">") || token.equals("1>")) {
                    if (i + 1 < parts.size()) {
                        redirectStdoutFile = parts.get(i + 1);
                        appendStdout = false;
                        parts = new ArrayList<>(parts.subList(0, i));
                    }
                    break;
                } else if (token.equals(">>") || token.equals("1>>")) {
                    if (i + 1 < parts.size()) {
                        redirectStdoutFile = parts.get(i + 1);
                        appendStdout = true;
                        parts = new ArrayList<>(parts.subList(0, i));
                    }
                    break;
                } else if (token.equals("2>")) {
                    if (i + 1 < parts.size()) {
                        redirectStderrFile = parts.get(i + 1);
                        appendStderr = false;
                        parts = new ArrayList<>(parts.subList(0, i));
                    }
                    break;
                } else if (token.equals("2>>")) {
                    if (i + 1 < parts.size()) {
                        redirectStderrFile = parts.get(i + 1);
                        appendStderr = true;
                        parts = new ArrayList<>(parts.subList(0, i));
                    }
                    break;
                }
            }

            if (parts.isEmpty()) continue;
            String command = parts.get(0);

            if (command.equals("exit")) {
                break;
            } 
            else if (command.equals("jobs")) {
                skipAutomaticReap = true;
                int totalJobs = jobsList.size();

                for (int i = 0; i < totalJobs; i++) {
                    BackgroundJob job = jobsList.get(i);
                    if (job.status.equals("Running") && !job.process.isAlive()) {
                        job.status = "Done";
                        if (job.command.endsWith(" &")) {
                            job.command = job.command.substring(0, job.command.length() - 2);
                        }
                    }
                }
                
                for (int i = 0; i < totalJobs; i++) {
                    BackgroundJob job = jobsList.get(i);
                    char marker = ' ';
                    if (i == totalJobs - 1) marker = '+';
                    else if (i == totalJobs - 2) marker = '-';

                    String formattedStatus = String.format("%-24s", job.status);
                    System.out.println("[" + job.id + "]" + marker + "  " + formattedStatus + job.command);
                }

                Iterator<BackgroundJob> iterator = jobsList.iterator();
                while (iterator.hasNext()) {
                    BackgroundJob job = iterator.next();
                    if (job.status.equals("Done")) {
                        iterator.remove();
                    }
                }
            }
            else if (isBuiltIn(command)) {
                PrintStream outStream = System.out;
                if (redirectStdoutFile != null) {
                    try {
                        File f = new File(redirectStdoutFile);
                        if (f.getParentFile() != null) f.getParentFile().mkdirs();
                        outStream = new PrintStream(new FileOutputStream(f, appendStdout));
                    } catch (Exception e) { e.printStackTrace(); }
                }

                // FIX: Ensure un-triggered stderr redirection files for built-ins are cleanly created empty
                if (redirectStderrFile != null) {
                    try {
                        File f = new File(redirectStderrFile);
                        if (f.getParentFile() != null) f.getParentFile().mkdirs();
                        if (!f.exists()) {
                            f.createNewFile();
                        }
                    } catch (Exception ignored) {}
                }

                executeBuiltIn(parts, System.in, outStream);
                if (outStream != System.out) outStream.close();
            } 
            else {
                String executable = findExecutable(command);
                if (executable != null) {
                    try {
                        ProcessBuilder pb = new ProcessBuilder(parts);
                        pb.directory(currentDirectory);

                        if (redirectStdoutFile != null) {
                            File f = new File(redirectStdoutFile);
                            if (f.getParentFile() != null) f.getParentFile().mkdirs();
                            pb.redirectOutput(appendStdout ? ProcessBuilder.Redirect.appendTo(f) : ProcessBuilder.Redirect.to(f));
                        } else pb.redirectOutput(ProcessBuilder.Redirect.INHERIT);

                        if (redirectStderrFile != null) {
                            File f = new File(redirectStderrFile);
                            if (f.getParentFile() != null) f.getParentFile().mkdirs();
                            pb.redirectError(appendStderr ? ProcessBuilder.Redirect.appendTo(f) : ProcessBuilder.Redirect.to(f));
                        } else pb.redirectError(ProcessBuilder.Redirect.INHERIT);

                        pb.redirectInput(ProcessBuilder.Redirect.INHERIT);
                        Process process = pb.start();

                        if (isBackground) {
                            int assignedJobId = 1;
                            if (!jobsList.isEmpty()) {
                                int maxId = 0;
                                for (BackgroundJob activeJob : jobsList) {
                                    if (activeJob.id > maxId) maxId = activeJob.id;
                                }
                                assignedJobId = maxId + 1;
                            }
                            System.out.println("[" + assignedJobId + "] " + process.pid());
                            String cmdString = String.join(" ", parts) + " &";
                            jobsList.add(new BackgroundJob(assignedJobId, process.pid(), cmdString, "Running", process));
                        } else {
                            process.waitFor();
                        }
                    } catch (Exception e) {
                        e.printStackTrace();
                    }
                } else {
                    System.out.println(command + ": command not found");
                }
            }
        }
    }
}