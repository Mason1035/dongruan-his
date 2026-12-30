package cn.dongruan.his;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

class QueueEventsTest {
    private MvcResult subscribe(MockMvc mvc) throws Exception {
        MvcResult stream = mvc.perform(get("/api/screen/events"))
                .andExpect(status().isOk())
                .andExpect(request().asyncStarted())
                .andReturn();
        assertThat(stream.getResponse().getContentAsString()).contains("retry:3000");
        return stream;
    }

    @Test
    void shutdownCompletesOpenAndLateStreamsWithoutDisablingReconnect() throws Exception {
        MockMvc mvc;
        MvcResult first;
        MvcResult second;
        try (var context = new AnnotationConfigApplicationContext(QueueEvents.class)) {
            mvc = MockMvcBuilders.standaloneSetup(context.getBean(QueueEvents.class)).build();
            first = subscribe(mvc);
            second = subscribe(mvc);
        }
        assertThat(first.getAsyncResult(1000)).isNull();
        assertThat(second.getAsyncResult(1000)).isNull();
        assertThat(subscribe(mvc).getAsyncResult(1000)).isNull();
    }
}
