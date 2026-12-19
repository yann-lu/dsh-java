package cn.xiaofuge.deepseek.harness.domain.todo.model.valobj;

/**
 * 待办项。
 *
 * @author luyan
 */
public record TodoItem(
        String content,
        Status status
) {
    public enum Status {
        PENDING("pending"),
        IN_PROGRESS("in_progress"),
        COMPLETED("completed");

        private final String wire;

        Status(String wire) {
            this.wire = wire;
        }

        public String wire() {
            return wire;
        }

        public static Status fromWire(String value) {
            return switch (value) {
                case "pending" -> PENDING;
                case "in_progress" -> IN_PROGRESS;
                case "completed" -> COMPLETED;
                default -> throw new IllegalArgumentException("unknown todo status: " + value);
            };
        }
    }

    public TodoItem {
        if (content == null || content.isBlank()) {
            throw new IllegalArgumentException("todo content must be non-empty");
        }
        if (status == null) {
            throw new IllegalArgumentException("todo status must be non-null");
        }
    }
}
