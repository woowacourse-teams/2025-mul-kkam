package backend.mulkkam.common.infrastructure.fcm.config;

import com.google.firebase.FirebaseApp;
import com.google.firebase.ThreadManager;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;

/**
 * SDK는 토큰마다 스레드 하나가 HTTP 응답을 기다린다. 기본 스레드풀은 100개로 고정이라 동시에 100건까지만 나간다.
 * 가상 스레드로 바꿔 동시에 보내는 양은 처리기가 정하게 한다.
 */
public class VirtualThreadManager extends ThreadManager {

    @Override
    protected ExecutorService getExecutor(FirebaseApp app) {
        return Executors.newVirtualThreadPerTaskExecutor();
    }

    @Override
    protected void releaseExecutor(FirebaseApp app, ExecutorService executor) {
        executor.shutdownNow();
    }

    @Override
    protected ThreadFactory getThreadFactory() {
        return Executors.defaultThreadFactory();
    }
}
