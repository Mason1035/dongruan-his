package cn.dongruan.his;

import java.io.IOException;
import java.time.Instant;
import java.util.concurrent.atomic.LongAdder;
import jakarta.servlet.*;
import jakarta.servlet.http.*;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

@Component
final class ApiMeter extends OncePerRequestFilter {
    private final LongAdder calls=new LongAdder(), serverErrors=new LongAdder(), slow=new LongAdder(),
            millis=new LongAdder(),limited=new LongAdder();
    private final Instant since=Instant.now();
    public record Counters(Instant since,long requests,long serverErrors,long limited,long slow,long meanMillis,long heapMiB,long heapMaxMiB) {}
    @Override protected boolean shouldNotFilter(HttpServletRequest r){
        return !r.getRequestURI().startsWith("/api/");
    }
    @Override protected void doFilterInternal(HttpServletRequest r,HttpServletResponse s,FilterChain chain)
            throws IOException,ServletException {
        long start=System.nanoTime(); boolean completed=false;
        try {chain.doFilter(r,s);completed=true;}
        finally {
            if(!r.isAsyncStarted()){
                calls.increment();
                if(!completed||s.getStatus()>=500)serverErrors.increment();
                if(s.getStatus()==429)limited.increment();
                long time=(System.nanoTime()-start)/1_000_000;
                millis.add(time);
                if(time>=1000)slow.increment();
            }
        }
    }
    Counters snapshot(){
        Runtime vm=Runtime.getRuntime(); long n=calls.sum();
        return new Counters(since,n,serverErrors.sum(),limited.sum(),slow.sum(),n==0?0:millis.sum()/n,
                (vm.totalMemory()-vm.freeMemory())/1048576,vm.maxMemory()/1048576);
    }
}
