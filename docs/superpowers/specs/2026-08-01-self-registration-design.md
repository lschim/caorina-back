# Auto-création de compte (étape 1 : sans validation email)

## Contexte

Aujourd'hui, seul un admin peut créer un compte (`POST /admin/users`, `AdminUserController` / `AppUserService.createUser`). L'objectif à terme (roadmap "Gestion de compte en self-service") est de permettre à un utilisateur de créer son propre compte, avec une vérification d'adresse email.

Ce document couvre uniquement la **première étape** : l'auto-création de compte, sans la vérification d'email (qui fera l'objet d'une étape et d'une spec séparées, avec l'envoi de mail via Resend).

## Périmètre

- Nouvel endpoint public d'auto-inscription.
- Le compte créé n'est **pas connecté automatiquement** (pas de JWT retourné) : la connexion se fera via `/auth/login` séparément. C'est un choix délibéré en prévision de l'étape suivante, où le compte devra être vérifié avant de pouvoir être pleinement utilisé.
- Le rôle du compte auto-créé est toujours `USER` — il ne peut pas être choisi par l'appelant (contrairement à la création admin via `CreateUserCmd`).
- Hors périmètre : vérification d'email, envoi de mail, mot de passe oublié — traités dans une étape ultérieure.

## Endpoint

`POST /auth/register` sur `AuthController`.

- Public (`permitAll`), au même titre que `POST /auth/login`.
- Ajout dans `SecurityConfig` : `.requestMatchers(HttpMethod.POST, "/auth/register").permitAll()`.
- Réponse succès : `201 Created` avec le corps `AppUserDto` (id, email, role, createdAt) — même DTO que celui retourné par la création admin.

## Commande

Nouveau record `RegisterCmd(String email, String password)`, distinct de `CreateUserCmd` : pas de champ `role`, pour qu'il soit impossible de s'auto-attribuer un rôle via ce endpoint (le rôle est fixé en dur à `AppUserRole.USER` côté service).

## Service

Nouvelle méthode `AppUserService.register(RegisterCmd cmd)` :

1. Valide le format de l'email (regex simple, cohérent avec le style de validation manuelle déjà en place dans `changePassword` — pas de Bean Validation/annotations, cette dépendance n'existe pas dans le projet). Format invalide → `IllegalArgumentException`.
2. Valide le mot de passe avec la même règle que `changePassword` (minimum 8 caractères). Cette règle est extraite dans une méthode privée partagée entre `register` et `changePassword` pour éviter la duplication. Trop court → `IllegalArgumentException`.
3. Vérifie l'unicité de l'email via `userRepository.findByEmail`. Si déjà pris → nouvelle `ConflictException`.
4. Encode le mot de passe (`PasswordEncoder` existant), crée un `AppUser` avec `role = AppUserRole.USER`, sauvegarde, retourne l'`AppUserDto`.

## Gestion d'erreurs

Nouvelle exception `ConflictException extends RuntimeException` (même forme que `NotFoundException`), avec un nouveau handler dans `RestGlobalExceptionHandler` :

```java
@ExceptionHandler(ConflictException.class)
public ResponseEntity<ErrorResponse> handleConflict(ConflictException ex) {
  return ResponseEntity.status(HttpStatus.CONFLICT)
      .body(new ErrorResponse(HttpStatus.CONFLICT.value(), ex.getMessage()));
}
```

Récapitulatif des réponses :

| Cas | Statut |
|---|---|
| Inscription réussie | 201 Created + AppUserDto |
| Email déjà utilisé | 409 Conflict |
| Format email invalide | 400 Bad Request |
| Mot de passe < 8 caractères | 400 Bad Request |

## Tests

Ajouts dans `AuthControllerIntegrationTest` (Testcontainers, pattern existant, pas de mock DB) :

- `register_shouldReturn201AndCreateUser_whenInputIsValid` — vérifie le statut, le corps de la réponse, et que le rôle stocké est bien `USER`.
- `register_shouldReturn409_whenEmailAlreadyExists`
- `register_shouldReturn400_whenEmailFormatIsInvalid`
- `register_shouldReturn400_whenPasswordIsTooShort`
- `register_shouldNotReturnAToken` (pas de connexion automatique — vérifie l'absence de champ `token` dans la réponse, ou plus simplement que le compte créé ne peut être utilisé qu'après un `/auth/login` séparé)

## Workflow de livraison

Travail effectué sur une branche dédiée (ex: `feature/self-registration`) pour permettre une revue via Pull Request avant merge, conformément à la prudence requise en prod (site en ligne depuis le 2026-07-10, pas de filet CI/CD).
