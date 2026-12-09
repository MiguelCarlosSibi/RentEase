package com.rentease;

import com.rentease.entity.Role;
import com.rentease.entity.User;
import com.rentease.entity.UserStatus;
import com.rentease.repository.UserRepository;
import com.rentease.service.MailService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.MediaType;
import org.springframework.mail.MailSendException;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Second external system: the SMTP mail server used for password reset emails. */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class MailResilienceTests {

    @Autowired MockMvc mvc;
    @Autowired UserRepository users;
    @Autowired PasswordEncoder encoder;

    @MockBean JavaMailSender mailSender;

    @Test
    void mailService_whenSmtpServerIsDown_doesNotThrow() {
        JavaMailSender sender = mock(JavaMailSender.class);
        doThrow(new MailSendException("SMTP server is down")).when(sender).send(any(SimpleMailMessage.class));
        @SuppressWarnings("unchecked")
        ObjectProvider<JavaMailSender> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(sender);

        MailService mail = new MailService(provider, "http://localhost:5173", "noreply@example.com", "", 15);
        User user = new User();
        user.setFullName("Mike");
        user.setEmail("mike@example.com");

        assertThatCode(() -> mail.sendPasswordReset(user, "raw-token")).doesNotThrowAnyException();
    }

    @Test
    void forgotPassword_whenSmtpServerIsDown_stillAnswersNormally() throws Exception {
        User user = new User();
        user.setFullName("Mike");
        user.setEmail("mike@example.com");
        user.setMobileNumber("09170000000");
        user.setPasswordHash(encoder.encode("Password123"));
        user.setRole(Role.TENANT);
        user.setStatus(UserStatus.ACTIVE);
        users.save(user);

        doThrow(new MailSendException("SMTP server is down")).when(mailSender).send(any(SimpleMailMessage.class));

        mvc.perform(post("/api/auth/forgot-password")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\": \"mike@example.com\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.message").exists());
    }
}
