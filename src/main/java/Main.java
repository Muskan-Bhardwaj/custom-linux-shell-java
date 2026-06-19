import java.io.File;
import java.io.FileWriter;
import java.io.IOException;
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
        Process process; // Reference to the native process for live monitoring

        BackgroundJob(int id, long pid, String command, String status, Process process) {
            this.id = id;
            this.pid = pid;
            this.command = command;
            this.status = status;
            this.process = process;
        }
    }

    private static File currentDirectory =
            new File(System.getProperty("user.dir"));
            
    private static List<BackgroundJob> jobsList = new ArrayList<>();

    // Shared reaping engine used automatically BEFORE each prompt
    private static void automaticPromptReap() {
        int totalJobs = jobsList.size();
        if (totalJobs == 0) {
            return;
        }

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
                if (i == totalJobs - 1) {
                    marker = '+';
                } else if (i == totalJobs - 2) {
                    marker = '-';
                }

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

        if (pathEnv == null) {
            return null;
        }

        String[] dirs = pathEnv.split(File.pathSeparator);

        for (String dir : dirs) {
            File file = new File(dir, cmd);

            if (file.exists() && file.isFile() && file.canExecute()) {
                return file.getAbsolutePath();
            }
        }

        return null;
    }

    private static List<String> parseCommand(String input) {
        List<String> tokens = new ArrayList<>();
        StringBuilder current = new StringBuilder();

        boolean inSingleQuotes = false;
        boolean inDoubleQuotes = false;

        for (int i = 0; i < input.length(); i++) {
            char ch = input.charAt(i);

            if (inSingleQuotes) {
                if (ch == '\'') {
                    inSingleQuotes = false;
                } else {
                    current.append(ch);
                }
                continue;
            }

            if (inDoubleQuotes) {
                if (ch == '"') {
                    inDoubleQuotes = false;
                } else if (ch == '\\') {
                    if (i + 1 < input.length()) {
                        char next = input.charAt(i + 1);

                        if (next == '"' || next == '\\') {
                            current.append(next);
                            i++;
                        } else {
                            current.append('\\');
                            current.append(next);
                            i++;
                        }
                    } else {
                        current.append('\\');
                    }
                } else {
                    current.append(ch);
                }
                continue;
            }

            // Handle backslash escape outside quotes
            if (ch == '\\') {
                if (i + 1 < input.length()) {
                    current.append(input.charAt(i + 1));
                    i++;
                }
            } else if (ch == '\'') {
                inSingleQuotes = true;
            } else if (ch == '"') {
                inDoubleQuotes = true;
            } else if (ch == '1' && i + 2 < input.length() && input.substring(i, i + 3).equals("1>>")) {
                if (current.length() > 0) {
                    tokens.add(current.toString());
                    current.setLength(0);
                }
                tokens.add("1>>");
                i += 2;
            } else if (ch == '1' && i + 1 < input.length() && input.charAt(i + 1) == '>') {
                if (current.length() > 0) {
                    tokens.add(current.toString());
                    current.setLength(0);
                }
                tokens.add("1>");
                i++;
            } else if (ch == '2' && i + 2 < input.length() && input.substring(i, i + 3).equals("2>>")) {
                if (current.length() > 0) {
                    tokens.add(current.toString());
                    current.setLength(0);
                }
                tokens.add("2>>");
                i += 2;
            } else if (ch == '2' && i + 1 < input.length() && input.charAt(i + 1) == '>') {
                if (current.length() > 0) {
                    tokens.add(current.toString());
                    current.setLength(0);
                }
                tokens.add("2>");
                i++;
            } else if (ch == '>' && i + 1 < input.length() && input.charAt(i + 1) == '>') {
                if (current.length() > 0) {
                    tokens.add(current.toString());
                    current.setLength(0);
                }
                tokens.add(">>");
                i++;
            } else if (ch == '>') {
                if (current.length() > 0) {
                    tokens.add(current.toString());
                    current.setLength(0);
                }
                tokens.add(">");
            } else if (ch == '|') {
                if (current.length() > 0) {
                    tokens.add(current.toString());
                    current.setLength(0);
                }
                tokens.add("|");
            } else if (Character.isWhitespace(ch)) {
                if (current.length() > 0) {
                    tokens.add(current.toString());
                    current.setLength(0);
                }
            } else {
                current.append(ch);
            }
        }

        if (current.length() > 0) {
            tokens.add(current.toString());
        }

        return tokens;
    }

    public static void main(String[] args) {
        Scanner sc = new Scanner(System.in);

        while (true) {
            // Automatic reaping executed right before displaying prompt markers
            automaticPromptReap();

            System.out.print("$ ");
            System.out.flush();

            if (!sc.hasNextLine()) {
                break;
            }

            String input = sc.nextLine();

            List<String> parts = parseCommand(input);

            // Check if the command should execute in the background
            boolean isBackground = false;
            if (!parts.isEmpty() && parts.get(parts.size() - 1).equals("&")) {
                isBackground = true;
                parts.remove(parts.size() - 1);
            }

            // Check if this is a pipeline command structure
            int pipeIndex = -1;
            for (int i = 0; i < parts.size(); i++) {
                if (parts.get(i).equals("|")) {
                    pipeIndex = i;
                    break;
                }
            }

            if (pipeIndex != -1) {
                // Pipeline branch logic execution setup
                List<String> parts1 = new ArrayList<>(parts.subList(0, pipeIndex));
                List<String> parts2 = new ArrayList<>(parts.subList(pipeIndex + 1, parts.size()));

                if (parts1.isEmpty() || parts2.isEmpty()) {
                    continue;
                }

                try {
                    ProcessBuilder pb1 = new ProcessBuilder(parts1);
                    ProcessBuilder pb2 = new ProcessBuilder(parts2);

                    pb1.directory(currentDirectory);
                    pb2.directory(currentDirectory);

                    // Hook outer edges to normal process streams
                    pb1.redirectInput(ProcessBuilder.Redirect.INHERIT);
                    pb1.redirectError(ProcessBuilder.Redirect.INHERIT);
                    pb2.redirectOutput(ProcessBuilder.Redirect.INHERIT);
                    pb2.redirectError(ProcessBuilder.Redirect.INHERIT);

                    List<ProcessBuilder> builders = List.of(pb1, pb2);
                    List<Process> processes = ProcessBuilder.startPipeline(builders);

                    if (isBackground) {
                        Process finalProcess = processes.get(processes.size() - 1);
                        long pid = finalProcess.pid();

                        int assignedJobId = 1;
                        if (!jobsList.isEmpty()) {
                            int maxId = 0;
                            for (BackgroundJob activeJob : jobsList) {
                                if (activeJob.id > maxId) {
                                    maxId = activeJob.id;
                                }
                            }
                            assignedJobId = maxId + 1;
                        }

                        System.out.println("[" + assignedJobId + "] " + pid);
                        String cmdString = String.join(" ", parts) + " &";
                        jobsList.add(new BackgroundJob(assignedJobId, pid, cmdString, "Running", finalProcess));
                    } else {
                        // Foreground blocks loop sequence waiting on pipeline endpoint
                        for (Process p : processes) {
                            p.waitFor();
                        }
                    }
                } catch (Exception e) {
                    e.printStackTrace();
                }
                continue;
            }

            String redirectStdoutFile = null;
            String redirectStderrFile = null;
            boolean appendStdout = false;
            boolean appendStderr = false;

            // Extract redirection operators and their target files cleanly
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

            if (parts.isEmpty()) {
                continue;
            }

            String command = parts.get(0);

            if (command.equals("exit")) {
                break;
            }

            else if (command.equals("jobs")) {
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
                    if (i == totalJobs - 1) {
                        marker = '+';
                    } else if (i == totalJobs - 2) {
                        marker = '-';
                    }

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

            else if (command.equals("echo")) {
                String output = "";
                if (parts.size() > 1) {
                    output = String.join(" ", parts.subList(1, parts.size()));
                }

                if (redirectStdoutFile != null) {
                    File f = new File(redirectStdoutFile);
                    if (f.getParentFile() != null) f.getParentFile().mkdirs();
                    try (java.io.PrintWriter pw = new java.io.PrintWriter(new FileWriter(f, appendStdout))) {
                        pw.println(output);
                    } catch (Exception e) {
                        e.printStackTrace();
                    }
                } else {
                    System.out.println(output);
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
            }

            else if (command.equals("pwd")) {
                String output = currentDirectory.getAbsolutePath();

                if (redirectStdoutFile != null) {
                    File f = new File(redirectStdoutFile);
                    if (f.getParentFile() != null) f.getParentFile().mkdirs();
                    try (java.io.PrintWriter pw = new java.io.PrintWriter(new FileWriter(f, appendStdout))) {
                        pw.println(output);
                    } catch (Exception e) {
                        e.printStackTrace();
                    }
                } else {
                    System.out.println(output);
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
            }

            else if (command.equals("cd")) {
                if (parts.size() < 2) {
                    continue;
                }

                String path = parts.get(1);
                File dir;

                if (path.equals("~")) {
                    dir = new File(System.getenv("HOME"));
                } else if (path.startsWith("/")) {
                    dir = new File(path);
                } else {
                    dir = new File(currentDirectory, path);
                }

                try {
                    dir = dir.getCanonicalFile();

                    if (dir.exists() && dir.isDirectory()) {
                        currentDirectory = dir;
                        if (redirectStderrFile != null) {
                            File f = new File(redirectStderrFile);
                            if (f.getParentFile() != null) f.getParentFile().mkdirs();
                            if (!f.exists()) {
                                f.createNewFile();
                            }
                        }
                    } else {
                        String errMsg = "cd: " + path + ": No such file or directory";
                        if (redirectStderrFile != null) {
                            File f = new File(redirectStderrFile);
                            if (f.getParentFile() != null) f.getParentFile().mkdirs();
                            try (java.io.PrintWriter pw = new java.io.PrintWriter(new FileWriter(f, appendStderr))) {
                                pw.println(errMsg);
                            } catch (Exception e) {
                                e.printStackTrace();
                            }
                        } else {
                            System.out.println(errMsg);
                        }
                    }
                } catch (IOException e) {
                    String errMsg = "cd: " + path + ": No such file or directory";
                    if (redirectStderrFile != null) {
                        File f = new File(redirectStderrFile);
                        if (f.getParentFile() != null) f.getParentFile().mkdirs();
                        try (java.io.PrintWriter pw = new java.io.PrintWriter(new FileWriter(f, appendStderr))) {
                            pw.println(errMsg);
                        } catch (Exception ex) {
                            ex.printStackTrace();
                        }
                    } else {
                        System.out.println(errMsg);
                    }
                }
            }

            else if (command.equals("type")) {
                if (parts.size() < 2) {
                    continue;
                }

                String cmd = parts.get(1);
                String output;

                if (cmd.equals("echo")
                        || cmd.equals("exit")
                        || cmd.equals("type")
                        || cmd.equals("pwd")
                        || cmd.equals("cd")
                        || cmd.equals("jobs")) {
                    output = cmd + " is a shell builtin";
                } else {
                    String executable = findExecutable(cmd);
                    if (executable != null) {
                        output = cmd + " is " + executable;
                    } else {
                        output = cmd + ": not found";
                    }
                }

                if (redirectStdoutFile != null) {
                    File f = new File(redirectStdoutFile);
                    if (f.getParentFile() != null) f.getParentFile().mkdirs();
                    try (java.io.PrintWriter pw = new java.io.PrintWriter(new FileWriter(f, appendStdout))) {
                        pw.println(output);
                    } catch (Exception e) {
                        e.printStackTrace();
                    }
                } else {
                    System.out.println(output);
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
                            
                            if (appendStdout) {
                                pb.redirectOutput(ProcessBuilder.Redirect.appendTo(f));
                            } else {
                                pb.redirectOutput(f);
                            }
                        } else {
                            pb.redirectOutput(ProcessBuilder.Redirect.INHERIT);
                        }

                        if (redirectStderrFile != null) {
                            File f = new File(redirectStderrFile);
                            if (f.getParentFile() != null) f.getParentFile().mkdirs();
                            
                            if (appendStderr) {
                                pb.redirectError(ProcessBuilder.Redirect.appendTo(f));
                            } else {
                                pb.redirectError(f);
                            }
                        } else {
                            pb.redirectError(ProcessBuilder.Redirect.INHERIT);
                        }

                        pb.redirectInput(ProcessBuilder.Redirect.INHERIT);

                        Process process = pb.start();
                        
                        if (isBackground) {
                            long pid = process.pid();
                            
                            int assignedJobId = 1; 
                            if (!jobsList.isEmpty()) {
                                int maxId = 0;
                                for (BackgroundJob activeJob : jobsList) {
                                    if (activeJob.id > maxId) {
                                        maxId = activeJob.id;
                                    }
                                }
                                assignedJobId = maxId + 1;
                            }
                            
                            System.out.println("[" + assignedJobId + "] " + pid);
                            
                            String cmdString = String.join(" ", parts) + " &";
                            jobsList.add(new BackgroundJob(assignedJobId, pid, cmdString, "Running", process));
                        } else {
                            process.waitFor();
                        }

                    } catch (Exception e) {
                        e.printStackTrace();
                    }
                } else {
                    String errMsg = command + ": command not found";
                    if (redirectStderrFile != null) {
                        File f = new File(redirectStderrFile);
                        if (f.getParentFile() != null) f.getParentFile().mkdirs();
                        try (java.io.PrintWriter pw = new java.io.PrintWriter(new FileWriter(f, appendStderr))) {
                            pw.println(errMsg);
                        } catch (Exception e) {
                            e.printStackTrace();
                        }
                    } else {
                        System.out.println(errMsg);
                    }
                }
            }
        }
    }
}