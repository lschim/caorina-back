package com.blacktogreen.caorina.controller;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.blacktogreen.caorina.model.AppUser;
import com.blacktogreen.caorina.model.AppUserRole;
import com.blacktogreen.caorina.service.JwtService;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@SpringBootTest
@ActiveProfiles("test")
@Testcontainers
@Transactional
@AutoConfigureMockMvc
class AuthControllerIntegrationTest {

  @ServiceConnection @Container
  static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine");

  @Autowired private MockMvc mvc;
  @Autowired private EntityManager entityManager;
  @Autowired private PasswordEncoder passwordEncoder;
  @Autowired private JwtService jwtService;

  private AppUser testUser;

  @BeforeEach
  void setUp() {
    testUser = new AppUser("test@tcm.fr", passwordEncoder.encode("secret"), AppUserRole.USER);
    entityManager.persist(testUser);
    entityManager.flush();
  }

  @Test
  void login_shouldReturn200WithToken_whenCredentialsAreValid() throws Exception {
    mvc.perform(
            post("/auth/login")
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    """
                    {"email":"test@tcm.fr","password":"secret"}
                    """))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.token").isNotEmpty())
        .andExpect(jsonPath("$.role").value("USER"));
  }

  @Test
  void login_shouldReturn401_whenPasswordIsWrong() throws Exception {
    mvc.perform(
            post("/auth/login")
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    """
                    {"email":"test@tcm.fr","password":"wrong"}
                    """))
        .andExpect(status().isUnauthorized());
  }

  @Test
  void login_shouldReturn401_whenEmailIsUnknown() throws Exception {
    mvc.perform(
            post("/auth/login")
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    """
                    {"email":"nobody@tcm.fr","password":"secret"}
                    """))
        .andExpect(status().isUnauthorized());
  }

  @Test
  void protectedRoute_shouldReturn401_withoutToken() throws Exception {
    mvc.perform(get("/api/drug-categories")).andExpect(status().isUnauthorized());
  }

  @Test
  void protectedRoute_shouldReturn200_withValidToken() throws Exception {
    String token = jwtService.generateToken(testUser);
    mvc.perform(get("/api/drug-categories").header("Authorization", "Bearer " + token))
        .andExpect(status().isOk());
  }

  @Test
  void me_shouldReturn200WithUserInfo_whenAuthenticated() throws Exception {
    String token = jwtService.generateToken(testUser);
    mvc.perform(get("/auth/me").header("Authorization", "Bearer " + token))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.email").value("test@tcm.fr"))
        .andExpect(jsonPath("$.role").value("USER"))
        .andExpect(jsonPath("$.id").isNotEmpty());
  }

  @Test
  void me_shouldReturn401_withoutToken() throws Exception {
    mvc.perform(get("/auth/me")).andExpect(status().isUnauthorized());
  }

  @Test
  void changePassword_shouldReturn204AndActuallyChangePassword_whenCurrentPasswordIsCorrect()
      throws Exception {
    String token = jwtService.generateToken(testUser);
    mvc.perform(
            patch("/auth/password")
                .header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    """
                    {"currentPassword":"secret","newPassword":"newSecret1"}
                    """))
        .andExpect(status().isNoContent());

    mvc.perform(
            post("/auth/login")
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    """
                    {"email":"test@tcm.fr","password":"secret"}
                    """))
        .andExpect(status().isUnauthorized());

    mvc.perform(
            post("/auth/login")
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    """
                    {"email":"test@tcm.fr","password":"newSecret1"}
                    """))
        .andExpect(status().isOk());
  }

  @Test
  void changePassword_shouldReturn400_whenCurrentPasswordIsWrong() throws Exception {
    String token = jwtService.generateToken(testUser);
    mvc.perform(
            patch("/auth/password")
                .header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    """
                    {"currentPassword":"wrong","newPassword":"newSecret1"}
                    """))
        .andExpect(status().isBadRequest());
  }

  @Test
  void changePassword_shouldReturn400_whenNewPasswordIsTooShort() throws Exception {
    String token = jwtService.generateToken(testUser);
    mvc.perform(
            patch("/auth/password")
                .header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    """
                    {"currentPassword":"secret","newPassword":"short"}
                    """))
        .andExpect(status().isBadRequest());
  }

  @Test
  void changePassword_shouldReturn401_withoutToken() throws Exception {
    mvc.perform(
            patch("/auth/password")
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    """
                    {"currentPassword":"secret","newPassword":"newSecret1"}
                    """))
        .andExpect(status().isUnauthorized());
  }

  @Test
  void register_shouldReturn201AndCreateUserWithUserRole_whenInputIsValid() throws Exception {
    mvc.perform(
            post("/auth/register")
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    """
                    {"email":"newuser@tcm.fr","password":"password1"}
                    """))
        .andExpect(status().isCreated())
        .andExpect(jsonPath("$.email").value("newuser@tcm.fr"))
        .andExpect(jsonPath("$.role").value("USER"))
        .andExpect(jsonPath("$.id").isNotEmpty());
  }

  @Test
  void register_shouldNotLogUserIn_soLoginIsStillRequiredAfterwards() throws Exception {
    mvc.perform(
            post("/auth/register")
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    """
                    {"email":"another@tcm.fr","password":"password1"}
                    """))
        .andExpect(status().isCreated())
        .andExpect(jsonPath("$.token").doesNotExist());

    mvc.perform(
            post("/auth/login")
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    """
                    {"email":"another@tcm.fr","password":"password1"}
                    """))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.token").isNotEmpty());
  }

  @Test
  void register_shouldReturn409_whenEmailAlreadyExists() throws Exception {
    mvc.perform(
            post("/auth/register")
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    """
                    {"email":"test@tcm.fr","password":"password1"}
                    """))
        .andExpect(status().isConflict());
  }

  @Test
  void register_shouldReturn400_whenEmailFormatIsInvalid() throws Exception {
    mvc.perform(
            post("/auth/register")
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    """
                    {"email":"not-an-email","password":"password1"}
                    """))
        .andExpect(status().isBadRequest());
  }

  @Test
  void register_shouldReturn400_whenPasswordIsTooShort() throws Exception {
    mvc.perform(
            post("/auth/register")
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    """
                    {"email":"shortpass@tcm.fr","password":"short"}
                    """))
        .andExpect(status().isBadRequest());
  }
}
