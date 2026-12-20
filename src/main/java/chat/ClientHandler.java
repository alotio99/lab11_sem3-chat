package chat;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.PrintWriter;
import java.net.Socket;
import java.nio.charset.StandardCharsets;

// обработчик одного подключения клиента, выполняется в отдельном потоке
public class ClientHandler implements Runnable {

    private static final Logger logger = LoggerFactory.getLogger(ClientHandler.class);

    private final Socket socket;
    private final ChatServer server;

    private BufferedReader in;
    private PrintWriter out;
    private String nickname;

    public ClientHandler(Socket socket, ChatServer server) {
        this.socket = socket;
        this.server = server;
    }

    public String getNickname() {
        return nickname;
    }

    // отправка строки клиенту
    public synchronized void send(String line) {
        if (out != null) {
            out.println(line);
        }
    }

    @Override
    public void run() {
        try {
            // потоки ввода-вывода в utf-8
            in = new BufferedReader(
                    new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8));
            out = new PrintWriter(
                    new OutputStreamWriter(socket.getOutputStream(), StandardCharsets.UTF_8), true);

            // первая строка от клиента должна содержать никнейм в формате NICK:<имя>
            String firstLine = in.readLine();
            if (firstLine == null || !firstLine.startsWith("NICK:")) {
                send("ERROR:первая команда должна быть NICK:<имя>");
                logger.warn("Клиент не передал никнейм при подключении");
                return;
            }

            String requestedNick = firstLine.substring("NICK:".length()).trim();
            if (requestedNick.isEmpty()) {
                send("ERROR:никнейм не может быть пустым");
                logger.warn("Клиент передал пустой никнейм");
                return;
            }

            // пытаемся зарегистрировать никнейм на сервере
            if (!server.registerClient(requestedNick, this)) {
                send("ERROR:никнейм уже занят");
                logger.warn("Попытка занять уже существующий никнейм: {}", requestedNick);
                return;
            }
            this.nickname = requestedNick;
            logger.info("Клиент подключился: {}", nickname);
            send("INFO:добро пожаловать, " + nickname);

            // основной цикл обработки команд клиента
            String line;
            while ((line = in.readLine()) != null) {
                if (line.isBlank()) {
                    continue;
                }

                if (line.equals("EXIT")) {
                    break;
                } else if (line.equals("LIST")) {
                    // клиент запросил список пользователей
                    send("USERS:" + server.getUsersList());
                } else if (line.startsWith("BROADCAST:")) {
                    // широковещательное сообщение всем
                    String text = line.substring("BROADCAST:".length());
                    if (text.isBlank()) {
                        send("ERROR:пустое сообщение");
                        logger.warn("Пустое широковещательное сообщение от {}", nickname);
                        continue;
                    }
                    logger.info("Входящее сообщение: от={}, кому=ALL, текст={}", nickname, text);
                    server.broadcast(nickname, text);
                } else if (line.startsWith("PRIVATE:")) {
                    // личное сообщение получателю
                    String rest = line.substring("PRIVATE:".length());
                    int sep = rest.indexOf(':');
                    if (sep <= 0 || sep == rest.length() - 1) {
                        send("ERROR:некорректный формат личного сообщения, ожидается PRIVATE:<кому>:<текст>");
                        logger.warn("Некорректный формат личного сообщения от {}", nickname);
                        continue;
                    }
                    String recipient = rest.substring(0, sep).trim();
                    String text = rest.substring(sep + 1);
                    if (text.isBlank()) {
                        send("ERROR:пустое сообщение");
                        logger.warn("Пустое личное сообщение от {}", nickname);
                        continue;
                    }
                    logger.info("Входящее сообщение: от={}, кому={}, текст={}", nickname, recipient, text);
                    boolean delivered = server.sendPrivate(nickname, recipient, text);
                    if (!delivered) {
                        send("ERROR:пользователь не найден: " + recipient);
                        logger.warn("Получатель не найден: от={}, кому={}", nickname, recipient);
                    } else {
                        send("INFO:личное сообщение отправлено пользователю " + recipient);
                    }
                } else {
                    send("ERROR:неизвестная команда");
                    logger.warn("Неизвестная команда от {}: {}", nickname, line);
                }
            }

        } catch (IOException e) {
            logger.error("Ошибка ввода-вывода у клиента {}", nickname, e);
        } finally {
            // корректно снимаем клиента с учета и закрываем ресурсы
            if (nickname != null) {
                server.unregisterClient(nickname);
                logger.info("Клиент отключился: {}", nickname);
            }
            closeQuietly();
        }
    }

    // закрытие сокета и потоков без лишних исключений
    private void closeQuietly() {
        try {
            if (in != null) {
                in.close();
            }
        } catch (IOException ignored) {
        }
        if (out != null) {
            out.close();
        }
        try {
            if (socket != null && !socket.isClosed()) {
                socket.close();
            }
        } catch (IOException ignored) {
        }
    }
}
