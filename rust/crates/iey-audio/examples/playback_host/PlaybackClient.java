import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.UnixDomainSocketAddress;
import java.nio.channels.Channels;
import java.nio.channels.SocketChannel;

// Each invocation models a fresh UI process attaching to an existing audio session.
class PlaybackClient {
    public static void main(String[] args) throws Exception {
        try (var socket = SocketChannel.open(UnixDomainSocketAddress.of(args[0]))) {
            Channels.newOutputStream(socket).write(args[1].charAt(0));
            var reader = new BufferedReader(new InputStreamReader(Channels.newInputStream(socket)));
            var reply = reader.readLine();
            if (reply != null) System.out.println(reply);
        }
    }
}
