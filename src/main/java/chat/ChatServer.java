package chat;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

// сервер чата: принимает подключения и обслуживает клиентов
public class ChatServer {

    private static final Logger logger = LoggerFactory.getLogger(ChatServer.class);

    // порт, на котором слушает сервер
    public static final int PORT = 8080;

    // потокобезопасная карта подключенных клиентов: никнейм -> обработчик
    private final Map<String, ClientHandler> clients = new ConcurrentHashMap<>();

    public static void main(String[] args) {
        new ChatServer().start();
    }

    public void start() {
        // try-with-resources закроет serverSocket при выходе из блока
        try (ServerSocket serverSocket = new ServerSocket(PORT)) {
            logger.info("Сервер запущен на порту {}", PORT);
            System.out.println("Сервер запущен на порту " + PORT);

            // бесконечно ждем новых подключений
            while (true) {
                // accept блокирует поток, пока не подключится новый клиент
                Socket socket = serverSocket.accept();
                logger.info("Новое подключение: {}", socket.getRemoteSocketAddress());

                // создаем обработчик и запускаем его в отдельном потоке
                ClientHandler handler = new ClientHandler(socket, this);
                new Thread(handler).start();
            }
        } catch (IOException e) {
            logger.error("Ошибка работы сервера", e);
        }
    }

    // регистрация клиента: возвращает false, если ник уже занят
    public boolean registerClient(String nickname, ClientHandler handler) {
        // putIfAbsent атомарно проверяет отсутствие ключа и добавляет его
        return clients.putIfAbsent(nickname, handler) == null;
    }

    // удаление клиента при отключении
    public void unregisterClient(String nickname) {
        clients.remove(nickname);
    }

    // список никнеймов через запятую
    public String getUsersList() {
        if (clients.isEmpty()) {
            return "нет пользователей";
        }
        return clients.keySet().stream()
                .sorted()
                .collect(Collectors.joining(", "));
    }

    // широковещательная отправка всем клиентам
    public void broadcast(String sender, String text) {
        // формируем строку по требуемому формату
        String message = "[" + sender + " -> ALL]: " + text;
        for (ClientHandler client : clients.values()) {
            client.send(message);
        }
    }

    // отправка личного сообщения конкретному получателю
    public boolean sendPrivate(String sender, String recipient, String text) {
        ClientHandler target = clients.get(recipient);
        if (target == null) {
            return false;
        }
        String message = "[" + sender + " -> " + recipient + "]: " + text;
        target.send(message);
        return true;
    }
}
