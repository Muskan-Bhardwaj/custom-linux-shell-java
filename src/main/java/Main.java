import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Scanner;

public class Main {

    private static File currentDirectory =
            new File(System.getProperty("user.dir"));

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
            } else if (ch == '1' && i + 1 < input.length() && input.charAt(i + 1) == '>') {
                if (current.length() > 0) {
                    tokens.add(current.toString());
                    current.setLength(0);
                }
                tokens.add("1>");
                i++;
            } else if (ch == '>') {
                if (current.length() > 0) {
                    tokens.add(current.toString());
                    current.setLength(0);
                }
                tokens.add(">");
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
            System.out.print("$ ");
            System.out.flush();

            if (!sc.hasNextLine()) {
                break;
            }

            String input = sc.nextLine();

            List<String> parts = parseCommand(input);

            String redirectFile = null;

            // Extract redirection operators and the target file
            for (int i = 0; i < parts.size(); i++) {
                if (parts.get(i).equals(">") || parts.get(i).equals("1>")) {
                    if (i + 1 < parts.size()) {
                        redirectFile = parts.get(i + 1);
                        // Truncate parts list to remove redirection tokens from command arguments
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

            else if (command.equals("echo")) {
                String output = "";
                if (parts.size() > 1) {
                    output = String.join(" ", parts.subList(1, parts.size()));
                }

                if (redirectFile != null) {
                    try (java.io.PrintWriter pw = new java.io.PrintWriter(new File(redirectFile))) {
                        pw.println(output);
                    } catch (Exception e) {
                        e.printStackTrace();
                    }
                } else {
                    System.out.println(output);
                }
            }

            else if (command.equals("pwd")) {
                String output = currentDirectory.getAbsolutePath();

                if (redirectFile != null) {
                    try (java.io.PrintWriter pw = new java.io.PrintWriter(new File(redirectFile))) {
                        pw.println(output);
                    } catch (Exception e) {
                        e.printStackTrace();
                    }
                } else {
                    System.out.println(output);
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
                    } else {
                        System.out.println("cd: " + path + ": No such file or directory");
                    }
                } catch (IOException e) {
                    System.out.println("cd: " + path + ": No such file or directory");
                }
            }

            else if (command.equals("type")) {
                if (parts.size() < 2) {
                    continue;
                }

                String cmd = parts.get(1);

                if (cmd.equals("echo")
                        || cmd.equals("exit")
                        || cmd.equals("type")
                        || cmd.equals("pwd")
                        || cmd.equals("cd")) {

                    System.out.println(cmd + " is a shell builtin");
                } else {
                    String executable = findExecutable(cmd);

                    if (executable != null) {
                        System.out.println(cmd + " is " + executable);
                    } else {
                        System.out.println(cmd + ": not found");
                    }
                }
            }

            else {
                String executable = findExecutable(command);

                if (executable != null) {
                    try {
                        ProcessBuilder pb = new ProcessBuilder(parts);
                        pb.directory(currentDirectory);
                        
                        if (redirectFile != null) {
                            // Redirect standard output to the specified file
                            pb.redirectOutput(new File(redirectFile));
                            // Redirect error output to the terminal directly
                            pb.redirectError(ProcessBuilder.Redirect.INHERIT);
                            // Redirect process input to terminal
                            pb.redirectInput(ProcessBuilder.Redirect.INHERIT);
                        } else {
                            pb.inheritIO();
                        }

                        Process process = pb.start();
                        process.waitFor();

                    } catch (Exception e) {
                        e.printStackTrace();
                    }
                } else {
                    System.out.println(command + ": command not found");
                }
            }
        }

        sc.close();
    }
}