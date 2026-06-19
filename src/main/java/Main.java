import java.io.ByteArrayOutputStream;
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
            if (job.status.equals("Done")) {
                char marker = ' ';
                if (i == totalJobs - 1) marker = '+';
                else if (i == totalJobs - 2) marker = '-';

                String formattedStatus = String.format("%-24s", job.status);
                System.out.println("[" + job.id + "]" + marker + "  " + formattedStatus + job.command);
            }
        }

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
            out.flush();
        } 
        else if (command.equals("pwd")) {
            out.println(currentDirectory.getAbsolutePath());
            out.flush();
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
            out.flush();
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
            out.flush();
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

            if (parts.contains("|")) {
                List<List<String>> pipelineStages = new ArrayList<>();
                List<String> currentStage = new ArrayList<>();
                
                for (String token : parts) {
                    if (token.equals("|")) {
                        if (!currentStage.isEmpty()) {
                            pipelineStages.add(currentStage);
                            currentStage = new ArrayList<>();
                        }
                    } else {
                        currentStage.add(token);
                    }
                }
                if (!currentStage.isEmpty()) {
                    pipelineStages.add(currentStage);
                }

                boolean containsBuiltIn = false;
                for (List<String> stage : pipelineStages) {
                    if (!stage.isEmpty() && isBuiltIn(stage.get(0))) {
                        containsBuiltIn = true;
                        if (stage.get(0).equals("jobs")) {
                            skipAutomaticReap = true;
                        }
                    }
                }

                try {
                    // Path A: Purely external commands use native operating system pipelines
                    if (!containsBuiltIn) {
                        List<ProcessBuilder> builders = new ArrayList<>();
                        for (List<String> stage : pipelineStages) {
                            ProcessBuilder pb = new ProcessBuilder(stage);
                            pb.directory(currentDirectory);
                            builders.add(pb);
                        }
                        
                        builders.get(0).redirectInput(ProcessBuilder.Redirect.INHERIT);
                        builders.get(builders.size() - 1).redirectOutput(ProcessBuilder.Redirect.INHERIT);
                        for (ProcessBuilder pb : builders) {
                            pb.redirectError(ProcessBuilder.Redirect.INHERIT);
                        }

                        List<Process> processes = ProcessBuilder.startPipeline(builders);

                        if (!isBackground) {
                            for (Process p : processes) p.waitFor();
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
                        continue;
                    }

                    // Path B: Dynamic manual multi-stage piping for segments containing shell built-ins
                    List<Thread> pipelineThreads = new ArrayList<>();
                    List<Process> externalProcesses = new ArrayList<>();
                    InputStream currentIn = System.in;
                    int totalStages = pipelineStages.size();

                    for (int i = 0; i < totalStages; i++) {
                        List<String> stageArgs = pipelineStages.get(i);
                        boolean isLastStage = (i == totalStages - 1);

                        final InputStream stageIn = currentIn;
                        final OutputStream stageOut;

                        if (!isLastStage) {
                            PipedOutputStream pipedOut = new PipedOutputStream();
                            PipedInputStream nextInPipe = new PipedInputStream(pipedOut);
                            stageOut = pipedOut;
                            currentIn = nextInPipe;
                        } else {
                            // Write final stage output to a temporary memory array instead of blocking System.out
                            stageOut = new ByteArrayOutputStream();
                        }

                        Thread stageThread;
                        if (isBuiltIn(stageArgs.get(0))) {
                            stageThread = new Thread(() -> {
                                try (PrintStream ps = new PrintStream(stageOut, true)) {
                                    executeBuiltIn(stageArgs, stageIn, ps);
                                } finally {
                                    try { stageOut.close(); } catch (IOException ignored) {}
                                }
                            });
                        } else {
                            ProcessBuilder pb = new ProcessBuilder(stageArgs);
                            pb.directory(currentDirectory);
                            pb.redirectError(ProcessBuilder.Redirect.INHERIT);

                            Process process = pb.start();
                            externalProcesses.add(process);

                            final int currentStageIndex = i;
                            stageThread = new Thread(() -> {
                                try {
                                    if (currentStageIndex > 0) {
                                        try (InputStream inSrc = stageIn;
                                             OutputStream procOut = process.getOutputStream()) {
                                            byte[] buffer = new byte[1024];
                                            int read;
                                            while ((read = inSrc.read(buffer)) != -1) {
                                                procOut.write(buffer, 0, read);
                                                procOut.flush();
                                            }
                                        }
                                    }
                                    try (InputStream procIn = process.getInputStream();
                                         OutputStream outDest = stageOut) {
                                        byte[] buffer = new byte[1024];
                                        int read;
                                        while ((read = procIn.read(buffer)) != -1) {
                                            outDest.write(buffer, 0, read);
                                            outDest.flush();
                                        }
                                    }
                                } catch (IOException ignored) {
                                } finally {
                                    try { stageOut.close(); } catch (IOException ignored) {}
                                }
                            });
                        }

                        stageThread.start();
                        pipelineThreads.add(stageThread);

                        // If it's the last stage, wait for it to complete and print its contents
                        if (isLastStage) {
                            stageThread.join();
                            if (stageOut instanceof ByteArrayOutputStream) {
                                System.out.print(((ByteArrayOutputStream) stageOut).toString());
                                System.out.flush();
                            }
                        }
                    }

                    if (!isBackground) {
                        for (Thread t : pipelineThreads) t.join();
                        for (Process p : externalProcesses) p.waitFor();
                    } else {
                        if (!externalProcesses.isEmpty()) {
                            Process targetProcess = externalProcesses.get(externalProcesses.size() - 1);
                            int assignedJobId = 1;
                            if (!jobsList.isEmpty()) {
                                int maxId = 0;
                                for (BackgroundJob job : jobsList) {
                                    if (job.id > maxId) maxId = job.id;
                                }
                                assignedJobId = maxId + 1;
                            }
                            System.out.println("[" + assignedJobId + "] " + targetProcess.pid());
                            String cmdString = String.join(" ", parts) + " &";
                            jobsList.add(new BackgroundJob(assignedJobId, targetProcess.pid(), cmdString, "Running", targetProcess));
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