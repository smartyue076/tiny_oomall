package cn.edu.ecnu.oomall.elasticsearch;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.task.TaskExecutor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import cn.edu.ecnu.oomall.core.exception.BusinessException;
import cn.edu.ecnu.oomall.messaging.ProductSnapshot;

@Service
public class RebuildService {
    private static final Logger log = LoggerFactory.getLogger(RebuildService.class);
    private final ProductClient products;
    private final ProductIndex index;
    private final TaskExecutor executor;
    private final Map<String, Task> tasks = new ConcurrentHashMap<>();
    private boolean running;

    public RebuildService(ProductClient products, ProductIndex index, TaskExecutor applicationTaskExecutor) {
        this.products = products;
        this.index = index;
        this.executor = applicationTaskExecutor;
    }

    public synchronized Task start() {
        if (running) {
            throw new BusinessException("REBUILD_RUNNING", HttpStatus.CONFLICT, "rebuild already running");
        }
        String id = UUID.randomUUID().toString();
        Task task = new Task(id, "RUNNING", 0, 0, 0);
        tasks.put(id, task);
        running = true;
        try {
            executor.execute(() -> rebuild(id));
        } catch (RuntimeException exception) {
            running = false;
            tasks.remove(id);
            throw exception;
        }
        return task;
    }

    public Task get(String id) {
        Task task = tasks.get(id);
        if (task == null) {
            throw new BusinessException("TASK_NOT_FOUND", HttpStatus.NOT_FOUND, "task not found");
        }
        return task;
    }

    private void rebuild(String id) {
        long total = 0;
        long success = 0;
        long after = 0;
        // 重建期间仍可查询旧索引。增量消息等别名切换后再按版本写入。
        synchronized (index) {
            try {
                String target = index.create();
                while (true) {
                    var page = products.snapshots(after);
                    if (page.isEmpty()) {
                        break;
                    }
                    total += page.size();
                    for (ProductSnapshot product : page) {
                        if (product.productId() <= after) {
                            throw new IllegalStateException("invalid snapshot order");
                        }
                        index.write(target, product, "snapshot-" + id);
                        after = product.productId();
                        success++;
                    }
                    tasks.put(id, new Task(id, "RUNNING", total, success, 0));
                }
                index.activate(target, total);
                tasks.put(id, new Task(id, "SUCCEEDED", total, success, 0));
            } catch (RuntimeException exception) {
                log.error("Cannot rebuild product index {}", id, exception);
                tasks.put(id, new Task(id, "FAILED", total, success, total - success));
            } finally {
                synchronized (this) {
                    running = false;
                }
            }
        }
    }

    public record Task(String taskId, String status, long total, long success, long failed) { }
}
