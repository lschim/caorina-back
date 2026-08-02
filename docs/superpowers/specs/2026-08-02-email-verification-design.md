# Vérification d'email (étape 2)

## Contexte

Suite à l'étape 1 (auto-création de compte, `POST /auth/register`), les comptes créés sont immédiatement utilisables sans aucune vérification de l'adresse email. La revue finale de l'étape 1 a explicitement signalé ce risque. Cette étape ajoute la vérification d'email : envoi d'un mail de confirmation via Resend, endpoint de vérification, et blocage du login tant que l'email n'est pas confirmé.

Backend uniquement (voir "Périmètre"). Le front n'a pas encore d'écran d'inscription ; la page de vérification front sera traitée dans une étape séparée.

## Périmètre

- Modèle de données : nouveaux champs sur `AppUser` pour le statut de vérification et le token.
- `EmailService` (interface) + `ResendEmailService` (implémentation Resend).
- Endpoints : `GET /auth/verify-email`, `POST /auth/resend-verification`.
- Blocage de `/auth/login` pour les comptes non vérifiés.
- Config déploiement (`caorina-deploy`) : variables d'environnement Resend.
- Hors périmètre : écrans front (page de vérification, formulaire d'inscription), rate limiting sur les nouveaux endpoints (même risque déjà identifié et différé sur `/auth/register`, voir note plus bas).

## Modèle de données

Nouvelle migration `V6__add_email_verification.sql` :

```sql
ALTER TABLE app_user
    ADD COLUMN email_verified BOOLEAN NOT NULL DEFAULT FALSE,
    ADD COLUMN verification_token VARCHAR(255),
    ADD COLUMN verification_token_expires_at TIMESTAMP;
```

`DEFAULT FALSE` s'applique aussi aux lignes déjà existantes (comptes créés par admin avant cette étape, y compris tout compte utilisé aujourd'hui pour se connecter). **Décision explicitement confirmée** : après déploiement, tous les comptes existants devront passer par `POST /auth/resend-verification` puis cliquer sur le lien reçu avant de pouvoir se reconnecter — aucune exception.

## `AppUser`

Trois nouveaux champs, avec setters (Lombok `@Setter`, comme `passwordHash`) :
- `boolean emailVerified`
- `String verificationToken`
- `LocalDateTime verificationTokenExpiresAt`

Le constructeur existant (`AppUser(String email, String passwordHash, AppUserRole role)`, utilisé par `createUser` admin et `register` auto-inscription) initialise désormais `emailVerified = false` par défaut, uniformément — pas de distinction entre les deux chemins de création. `AppUserService.createUser` (admin) n'est pas modifié davantage : un compte créé par un admin reste non vérifié et sans token tant que personne n'appelle `resend-verification` pour lui — acceptable, ce chemin de création n'a plus vocation à être utilisé.

## `AppUserRepository`

Ajout de `Optional<AppUser> findByVerificationToken(String token)`.

## `EmailService` + `ResendEmailService`

```java
package com.blacktogreen.caorina.service;

public interface EmailService {
  void sendVerificationEmail(String toEmail, String verificationLink);
}
```

`ResendEmailService implements EmailService`, actif sur tous les profils sauf `test` (`@Profile("!test")`) :
- Utilise `RestClient` (déjà disponible via `spring-boot-starter-webmvc`, aucune nouvelle dépendance Maven).
- Construit avec `@Value("${resend.api-key}")` et `@Value("${resend.from-email}")`, même style que `JwtService`.
- `POST https://api.resend.com/emails` avec `Authorization: Bearer <api-key>`, body JSON `{from, to: [toEmail], subject, html}`.
- Corps HTML simple en français : lien de vérification cliquable, mention "ce lien expire dans 24 heures".

**Gestion d'erreur** : si l'appel à Resend échoue (exception réseau, erreur API), l'inscription (ou le renvoi) **réussit quand même** — l'erreur est loguée (log niveau WARN avec l'email concerné) mais ne remonte pas comme une erreur HTTP au client. Un service tiers indisponible ne doit pas bloquer la création de compte.

Pour les tests (profil `test`) : `StubEmailService` (`src/test/java/.../service/StubEmailService.java`), `@Service @Profile("test")`, implémente `EmailService` en enregistrant les appels en mémoire (liste de `(toEmail, verificationLink)`) pour permettre aux tests d'intégration de vérifier qu'un email "aurait été envoyé", sans appel réseau réel.

## Génération et validation du token

- Token : `UUID.randomUUID().toString()`.
- Expiration : 24 heures à partir de la génération (`LocalDateTime.now().plusHours(24)`).
- Un nouveau token invalide implicitement l'ancien (un seul token actif par compte, écrasé à chaque génération).

## `AppUserService` — nouvelles méthodes

### `register` (modifié)

Après la construction de l'`AppUser` (rôle `USER`, `emailVerified = false` via le constructeur) :
1. Générer et affecter `verificationToken` + `verificationTokenExpiresAt` (+24h).
2. Sauvegarder.
3. Appeler `emailService.sendVerificationEmail(email, frontendUrl + "/verify-email?token=" + token)` — `frontendUrl` injecté via `@Value("${frontend.url}")` dans `AppUserService` (même propriété que celle déjà utilisée par `CorsConfig`).
4. Toujours retourner l'`AppUserDto`, même si l'envoi d'email a échoué (cf. gestion d'erreur ci-dessus).

### `verifyEmail(String token)`

```java
AppUser user = userRepository.findByVerificationToken(token)
    .filter(u -> u.getVerificationTokenExpiresAt() != null
        && u.getVerificationTokenExpiresAt().isAfter(LocalDateTime.now()))
    .orElseThrow(() -> new IllegalArgumentException("lien de vérification invalide ou expiré"));
user.setEmailVerified(true);
user.setVerificationToken(null);
user.setVerificationTokenExpiresAt(null);
userRepository.save(user);
```

Un token inconnu ou expiré produit la même erreur (`IllegalArgumentException` → 400) — pas de distinction dans le message, pour rester simple.

### `resendVerification(String email)`

```java
AppUser user = userRepository.findByEmail(email)
    .orElseThrow(() -> new NotFoundException("User not found: " + email));
if (user.isEmailVerified()) {
  throw new IllegalArgumentException("cet email est déjà vérifié");
}
user.setVerificationToken(UUID.randomUUID().toString());
user.setVerificationTokenExpiresAt(LocalDateTime.now().plusHours(24));
userRepository.save(user);
emailService.sendVerificationEmail(email, frontendUrl + "/verify-email?token=" + user.getVerificationToken());
```

Fonctionne aussi bien pour un compte qui n'a jamais eu de token (cas des comptes existants migrés en `email_verified = false`) que pour un compte dont le token a expiré.

## Endpoints (`AuthController`)

| Endpoint | Sécurité | Succès | Erreurs |
|---|---|---|---|
| `GET /auth/verify-email?token=...` | public | 204 | 400 si token invalide/expiré |
| `POST /auth/resend-verification` `{email}` | public | 204 | 404 si email inconnu, 400 si déjà vérifié |

Ajout dans `SecurityConfig` : ces deux routes rejoignent `permitAll` (comme `/auth/login` et `/auth/register`).

## Blocage du login

Nouvelle `EmailNotVerifiedException extends RuntimeException` (même forme que `ConflictException`), avec handler dans `RestGlobalExceptionHandler` → **403 Forbidden**.

`AuthController.login` modifié : la vérification du mot de passe reste inchangée (échec → 401, comme aujourd'hui — pas de fuite d'information sur le statut de vérification via un mauvais mot de passe). Si le mot de passe est correct mais `emailVerified == false`, lever `EmailNotVerifiedException` avant de générer le JWT.

## Config déploiement

`caorina-back` :
- `application-dev.properties` / `application-prod.properties` : `resend.api-key=${RESEND_API_KEY}`, `resend.from-email=${RESEND_FROM_EMAIL}`.
- `application-test.properties` : pas besoin (profil `test` utilise `StubEmailService`, ces propriétés ne sont jamais lues).

`caorina-deploy` :
- `.env.example` : ajout de `RESEND_API_KEY=changeme` et `RESEND_FROM_EMAIL=noreply@example.com`.
- `docker-compose.prod.yml` : ajout de `RESEND_API_KEY: ${RESEND_API_KEY}` et `RESEND_FROM_EMAIL: ${RESEND_FROM_EMAIL}` dans `environment:` du service `back`, même pattern que `JWT_SECRET`.

## Tests

Testcontainers + MockMvc (pattern existant), `StubEmailService` pour observer les envois sans réseau :

- `register` : le compte créé a `emailVerified = false`, un token non nul est généré, `StubEmailService` a bien reçu un appel avec le bon email et un lien contenant le token.
- `verifyEmail` avec token valide et non expiré → 204, `emailVerified` passe à `true`, token et expiration remis à `null`.
- `verifyEmail` avec token inconnu → 400.
- `verifyEmail` avec token expiré (construit directement en base via `EntityManager`, `verificationTokenExpiresAt` dans le passé) → 400.
- `login` sur un compte non vérifié avec bon mot de passe → 403.
- `login` sur un compte non vérifié avec mauvais mot de passe → 401 (pas 403 — le mot de passe est vérifié en premier).
- `login` après vérification réussie → 200 avec token.
- `resendVerification` avec email inconnu → 404.
- `resendVerification` avec email déjà vérifié → 400.
- `resendVerification` avec email valide non vérifié → 204, nouveau token généré (différent de l'éventuel ancien), nouvel appel enregistré par `StubEmailService`.

## Workflow de livraison

Nouvelle branche dédiée (ex: `feature/email-verification`), PR à faire relire avant merge — même processus que l'étape 1.
