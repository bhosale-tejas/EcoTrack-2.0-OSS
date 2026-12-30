// Disposable local RabbitMQ fixture publisher. Never connect it to shared data.
import com.rabbitmq.client.*;
import java.io.*;
import java.util.*;

class RewardFixtures {
    public static void main(String[] args) throws Exception {
        var factory = new ConnectionFactory();
        factory.setHost("127.0.0.1");
        factory.setPort(15673);
        factory.setVirtualHost("foundation");
        var civic = "civic".equals(args[0]);
        factory.setUsername(civic ? "civic_dev" : "carbon_dev");
        factory.setPassword(System.getenv(civic ? "CIVIC_BROKER_PASSWORD" : "CARBON_BROKER_PASSWORD"));
        String exchange = civic ? "civic.events" : "carbon.events";
        String type = civic ? "Complaint.VerifiedClosed.v1" : "Carbon.AssessmentEligible.v1";
        try (Connection conn = factory.newConnection(); Channel channel = conn.createChannel()) {
            channel.confirmSelect();
            var reader = new BufferedReader(new InputStreamReader(System.in));
            String line;
            while ((line = reader.readLine()) != null) {
                String[] fields = line.split(" ", 2);
                var props = new AMQP.BasicProperties.Builder()
                    .messageId(UUID.fromString(fields[0]).toString())
                    .deliveryMode(2).contentType("application/json").build();
                channel.basicPublish(exchange, type, true, props, Base64.getDecoder().decode(fields[1]));
            }
            channel.waitForConfirmsOrDie(5000);
        }
    }
}
