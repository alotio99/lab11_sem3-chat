package chat;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.PrintWriter;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.Scanner;

// консольный клиент чата
public class ChatClient {

    // адрес сервера
    private static final String HOST = "localhost";

    private Socket socket;
    private BufferedReader in;
    private PrintWriter out;
    private String nickname;

    // флаг работы клиента
    private volatile boolean running = true;

    // блокировка и переменная для ожидания ответа со списком пользователей
    private final Object usersLock = new Object();
    private String usersResponse = null;

    public static void main(String[] args) {
        new ChatClient().start();
    }

    public void start() {
        // сканер для чтения ввода с консоли в utf-8
        Scanner scanner = new Scanner(System.in, StandardCharsets.UTF_8);

        // запрашиваем никнейм до подключения к серверу
        System.out.print("Введите никнейм: ");
        String nick = scanner.nextLine().trim();
        if (nick.isEmpty()) {
            System.out.println("Никнейм не может быть пустым");
            return;
        }
        this.nickname = nick;

        try {
            // подключаемся к серверу
            socket = new Socket(HOST, ChatServer.PORT);

            in = new BufferedReader(
                    new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8));
            out = new PrintWriter(
                    new OutputStreamWriter(socket.getOutputStream(), StandardCharsets.UTF_8), true);

            // отправляем никнейм серверу сразу после подключения
            out.println("NICK:" + nickname);

            // читаем первый ответ сервера
            String response = in.readLine();
            if (response == null) {
                System.out.println("Сервер закрыл соединение");
                return;
            }
            if (response.startsWith("ERROR:")) {
                System.out.println("Ошибка подключения: " + response.substring(6));
                closeQuietly();
                return;
            }
            if (response.startsWith("INFO:")) {
                System.out.println("[система] " + response.substring(5));
            }

            // запускаем отдельный поток для чтения входящих сообщений
            Thread readerThread = new Thread(this::readLoop, "reader");
            readerThread.setDaemon(true);
            readerThread.start();

            // основной цикл выбора действий в консоли
            while (running) {
                System.out.println();
                System.out.println("1 - широковещательное сообщение");
                System.out.println("2 - личное сообщение");
                System.out.println("3 - список пользователей");
                System.out.println("0 - выход");
                System.out.print("Выбор: ");

                String choice = scanner.nextLine().trim();

                switch (choice) {
                    case "1" -> sendBroadcast(scanner);
                    case "2" -> sendPrivate(scanner);
                    case "3" -> showUsersList();
                    case "0" -> {
                        running = false;
                        out.println("EXIT");
                    }
                    default -> System.out.println("неизвестный пункт меню");
                }
            }

        } catch (IOException e) {
            System.out.println("Ошибка подключения к серверу: " + e.getMessage());
        } finally {
            closeQuietly();
            scanner.close();
        }
    }

    // чтение входящих строк от сервера в отдельном потоке
    private void readLoop() {
        try {
            String line;
            while (running && (line = in.readLine()) != null) {
                if (line.startsWith("USERS:")) {
                    // это ответ на запрос списка пользователей
                    synchronized (usersLock) {
                        usersResponse = line.substring("USERS:".length());
                        usersLock.notifyAll();
                    }
                } else if (line.startsWith("INFO:")) {
                    System.out.println("\n[система] " + line.substring(5));
                } else if (line.startsWith("ERROR:")) {
                    System.out.println("\n[ошибка] " + line.substring(6));
                } else {
                    // сообщения вида [отправитель -> получатель]: текст
                    System.out.println("\n" + line);
                }
            }
        } catch (IOException e) {
            if (running) {
                System.out.println("\nсоединение с сервером потеряно");
            }
        } finally {
            running = false;
        }
    }

    // отправка широковещательного сообщения
    private void sendBroadcast(Scanner scanner) {
        System.out.print("Текст сообщения: ");
        String text = scanner.nextLine().trim();
        if (text.isEmpty()) {
            System.out.println("сообщение не может быть пустым");
            return;
        }
        out.println("BROADCAST:" + text);
    }

    // отправка личного сообщения с запросом списка пользователей
    private void sendPrivate(Scanner scanner) {
        // запрашиваем у сервера список пользователей и выводим его
        String users = requestUsersList();
        if (users == null) {
            System.out.println("не удалось получить список пользователей");
            return;
        }
        System.out.println("Подключенные пользователи: " + users);

        System.out.print("Кому (никнейм): ");
        String recipient = scanner.nextLine().trim();
        if (recipient.isEmpty()) {
            System.out.println("получатель не указан");
            return;
        }
        System.out.print("Текст сообщения: ");
        String text = scanner.nextLine().trim();
        if (text.isEmpty()) {
            System.out.println("сообщение не может быть пустым");
            return;
        }
        out.println("PRIVATE:" + recipient + ":" + text);
    }

    // вывод списка пользователей по отдельной команде меню
    private void showUsersList() {
        String users = requestUsersList();
        if (users == null) {
            System.out.println("не удалось получить список пользователей");
        } else {
            System.out.println("Подключенные пользователи: " + users);
        }
    }

    // отправляет LIST на сервер и ждет ответа USERS:...
    private String requestUsersList() {
        synchronized (usersLock) {
            usersResponse = null;
            out.println("LIST");
            long deadline = System.currentTimeMillis() + 3000;
            while (usersResponse == null) {
                long remaining = deadline - System.currentTimeMillis();
                if (remaining <= 0) {
                    return null;
                }
                try {
                    usersLock.wait(remaining);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return null;
                }
            }
            return usersResponse;
        }
    }

    // корректное закрытие сокета
    private void closeQuietly() {
        if (out != null) {
            out.close();
        }
        try {
            if (in != null) {
                in.close();
            }
        } catch (IOException ignored) {
        }
        try {
            if (socket != null && !socket.isClosed()) {
                socket.close();
            }
        } catch (IOException ignored) {
        }
    }
}