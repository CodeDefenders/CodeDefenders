/*
 * Copyright (C) 2016-2025 Code Defenders contributors
 *
 * This file is part of Code Defenders.
 *
 * Code Defenders is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or (at
 * your option) any later version.
 *
 * Code Defenders is distributed in the hope that it will be useful, but
 * WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU
 * General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with Code Defenders. If not, see <http://www.gnu.org/licenses/>.
 */
package org.codedefenders.servlets.games.puzzle;

import java.io.IOException;
import java.sql.Timestamp;
import java.util.List;
import java.util.Optional;

import jakarta.inject.Inject;
import jakarta.servlet.ServletException;
import jakarta.servlet.annotation.WebServlet;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;

import org.apache.commons.text.StringEscapeUtils;
import org.codedefenders.arcade.mutle.persistence.MutleRepository;
import org.codedefenders.auth.CodeDefendersAuth;
import org.codedefenders.beans.game.PreviousSubmissionBean;
import org.codedefenders.beans.message.MessagesBean;
import org.codedefenders.database.EventDAO;
import org.codedefenders.database.TargetExecutionDAO;
import org.codedefenders.execution.AntRunner.ExecutionLimitException;
import org.codedefenders.execution.IMutationTester;
import org.codedefenders.execution.TargetExecution;
import org.codedefenders.game.GameMode;
import org.codedefenders.game.GameState;
import org.codedefenders.game.Mutant;
import org.codedefenders.game.Role;
import org.codedefenders.game.Test;
import org.codedefenders.game.puzzle.Puzzle;
import org.codedefenders.game.puzzle.PuzzleChapter;
import org.codedefenders.game.puzzle.PuzzleGame;
import org.codedefenders.game.puzzle.PuzzleType;
import org.codedefenders.game.puzzle.solving.MutantSolvingStrategy;
import org.codedefenders.game.puzzle.solving.TestSolvingStrategy;
import org.codedefenders.model.Event;
import org.codedefenders.model.EventStatus;
import org.codedefenders.model.EventType;
import org.codedefenders.notification.INotificationService;
import org.codedefenders.notification.events.server.equivalence.EquivalenceDuelResultEvent;
import org.codedefenders.notification.events.server.game.GameSolvedEvent;
import org.codedefenders.notification.events.server.mutant.MutantCompiledEvent;
import org.codedefenders.notification.events.server.mutant.MutantDuplicateCheckedEvent;
import org.codedefenders.notification.events.server.mutant.MutantSubmittedEvent;
import org.codedefenders.notification.events.server.mutant.MutantTestedEvent;
import org.codedefenders.notification.events.server.mutant.MutantValidatedEvent;
import org.codedefenders.notification.events.server.test.TestSubmittedEvent;
import org.codedefenders.notification.events.server.test.TestTestedMutantsEvent;
import org.codedefenders.notification.events.server.test.TestValidatedEvent;
import org.codedefenders.persistence.database.MutantRepository;
import org.codedefenders.persistence.database.PlayerRepository;
import org.codedefenders.persistence.database.PuzzleRepository;
import org.codedefenders.persistence.database.TestRepository;
import org.codedefenders.persistence.database.UserRepository;
import org.codedefenders.persistence.database.ValidationRepository;
import org.codedefenders.service.I18nService;
import org.codedefenders.service.game.GameService;
import org.codedefenders.servlets.games.GameManagingUtils;
import org.codedefenders.servlets.games.GameProducer;
import org.codedefenders.servlets.util.Redirect;
import org.codedefenders.servlets.util.ServletUtils;
import org.codedefenders.util.Paths;
import org.codedefenders.util.URLUtils;
import org.codedefenders.validation.code.CodeValidationResult;
import org.codedefenders.validation.code.MutantValidationRuleSet;
import org.codedefenders.validation.code.MutantValidator;
import org.codedefenders.validation.code.TestValidator;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.xnap.commons.i18n.I18n;

import static jakarta.servlet.http.HttpServletResponse.SC_BAD_REQUEST;
import static jakarta.servlet.http.HttpServletResponse.SC_FORBIDDEN;
import static org.codedefenders.execution.TargetExecution.Target.COMPILE_MUTANT;
import static org.codedefenders.execution.TargetExecution.Target.COMPILE_TEST;
import static org.codedefenders.execution.TargetExecution.Target.TEST_ORIGINAL;
import static org.codedefenders.game.Mutant.Equivalence.PROVEN_NO;
import static org.codedefenders.game.puzzle.solving.MutantSolvingStrategy.Types.SURVIVED_ALL_MUTANTS;
import static org.codedefenders.servlets.util.ServletUtils.gameId;
import static org.codedefenders.servlets.util.ServletUtils.getIntParameter;
import static org.codedefenders.servlets.util.ServletUtils.getStringParameter;
import static org.codedefenders.util.Constants.DUMMY_ATTACKER_USER_ID;
import static org.codedefenders.util.Constants.DUMMY_DEFENDER_USER_ID;
import static org.codedefenders.util.Constants.MODE_PUZZLE_DIR;
import static org.codedefenders.util.Constants.MUTANT_COMPILED_MESSAGE;
import static org.codedefenders.util.Constants.MUTANT_CREATION_ERROR_MESSAGE;
import static org.codedefenders.util.Constants.MUTANT_DUPLICATED_MESSAGE;
import static org.codedefenders.util.Constants.MUTANT_UNCOMPILABLE_MESSAGE;
import static org.codedefenders.util.Constants.PUZZLE_GAME_ATTACKER_VIEW_JSP;
import static org.codedefenders.util.Constants.PUZZLE_GAME_DEFENDER_VIEW_JSP;
import static org.codedefenders.util.Constants.PUZZLE_GAME_EQUIVALENCE_VIEW_JSP;
import static org.codedefenders.util.Constants.REQUEST_ATTRIBUTE_PUZZLE_GAME;
import static org.codedefenders.util.Constants.TEST_DID_NOT_COMPILE_MESSAGE;
import static org.codedefenders.util.Constants.TEST_DID_NOT_PASS_ON_CUT_MESSAGE;
import static org.codedefenders.util.Constants.TEST_GENERIC_ERROR_MESSAGE;
import static org.codedefenders.util.Constants.TEST_INVALID_MESSAGE;
import static org.codedefenders.util.Constants.TEST_PASSED_ON_CUT_MESSAGE;


/**
 * This {@link HttpServlet} handles retrieval and in-game management for {@link PuzzleGame PuzzleGames}.
 *
 * <p>{@code GET} requests allow accessing puzzle games and {@code POST} requests handle creating of tests or mutants.
 *
 * <p>Serves under {@code /puzzlegame}.
 *
 * @author <a href="https://github.com/werli">Phil Werli</a>
 * @see PuzzleGame
 */
@WebServlet(org.codedefenders.util.Paths.PUZZLE_GAME)
public class PuzzleGameManager extends HttpServlet {
    private static final Logger logger = LoggerFactory.getLogger(PuzzleGameManager.class);

    @Inject
    private GameManagingUtils gameManagingUtils;

    @Inject
    private IMutationTester mutationTester;

    @Inject
    private INotificationService notificationService;

    @Inject
    private MessagesBean messages;

    @Inject
    private CodeDefendersAuth login;

    @Inject
    private PreviousSubmissionBean previousSubmission;

    @Inject
    private EventDAO eventDAO;

    @Inject
    private GameProducer gameProducer;

    @Inject
    private UserRepository userRepo;

    @Inject
    private GameService gameService;

    @Inject
    private URLUtils url;

    @Inject
    private PuzzleRepository puzzleRepo;

    @Inject
    private MutleRepository mutleRepository;

    @Inject
    private MutantRepository mutantRepo;

    @Inject
    private TestRepository testRepo;

    @Inject
    private I18nService i18nService;

    @Inject
    private TestValidator testValidator;

    @Inject
    private MutantValidator mutantValidator;
    @Inject
    private ValidationRepository validationRepository;

    @Inject
    private PlayerRepository playerRepository;

    @Override
    protected void service(HttpServletRequest request, HttpServletResponse response)
            throws ServletException, IOException {
        try {
            super.service(request, response);
        } catch (ExecutionLimitException e) {
            logger.warn("Game execution rejected", e);
            ServletUtils.executionRejected(request, response, previousSubmission, messages);
        }
    }

    @Override
    protected void doGet(HttpServletRequest request,
                         HttpServletResponse response) throws ServletException, IOException {
        if (redirectMutleGame(request, response)) {
            return;
        }
        if (!puzzleRepo.checkPuzzlesEnabled() || !puzzleRepo.checkActivePuzzlesExist()) {
            // Send users to the home page
            response.sendRedirect(url.forPath("/"));
            return;
        }
        final PuzzleGame game;

        final Optional<Integer> gameIdOpt = gameId(request);
        boolean fromGameId = gameIdOpt.isPresent(); // else from puzzleId
        if (fromGameId) {
            final int gameId = gameIdOpt.get();
            gameProducer.setGameId(gameId);
            game = puzzleRepo.getPuzzleGameForId(gameId);

            if (game == null) {
                logger.error("Cannot retrieve puzzle game page. Failed to retrieve puzzle game from database"
                        + "for gameId: {}.", gameId);
                response.sendRedirect(url.forPath(Paths.PUZZLE_OVERVIEW));
                return;
            }

            if (game.getCreatorId() != login.getUserId()) {
                logger.error("Cannot retrieve puzzle game page. User {} is not creator of the requested game: {}.",
                        login.getUserId(), gameId);
                response.sendRedirect(url.forPath(Paths.PUZZLE_OVERVIEW));
                return;
            }
        } else {
            final Optional<Integer> puzzleIdOpt = getIntParameter(request, "puzzleId");
            if (puzzleIdOpt.isEmpty()) {
                logger.error("Cannot retrieve puzzle game page. Failed to retrieve gameId and puzzleId from request.");
                response.sendRedirect(url.forPath(Paths.PUZZLE_OVERVIEW));
                return;
            }
            final int puzzleId = puzzleIdOpt.get();
            game = puzzleRepo.getLatestPuzzleGameForPuzzleAndUser(puzzleId, login.getUserId());
            if (game == null) {
                logger.info("Failed to retrieve puzzle game from database. Creating game for puzzleId {} and userId {}",
                        puzzleId, login.getUserId());
                createGame(login.getUserId(), request, response);
                return;
            } else {
                gameProducer.setGameId(game.getId());
            }
        }

        request.setAttribute(REQUEST_ATTRIBUTE_PUZZLE_GAME, game);

        // Resolve localized texts for the puzzle and its chapter
        var i18n = i18nService.getI18n(request);
        var userLang = i18n.getLocale().getLanguage();
        var defaultLang = i18nService.getDefaultLocale().getLanguage();
        var puzzleText = puzzleRepo.getPuzzleTextWithFallback(game.getPuzzleId(), userLang, defaultLang);
        request.setAttribute("puzzleTitle", puzzleText != null ? puzzleText.title() : "");
        request.setAttribute("puzzleDescription", puzzleText != null ? puzzleText.description() : "");
        var chapterText = puzzleRepo.getPuzzleChapterTextWithFallback(
                game.getPuzzle().getChapterId(), userLang, defaultLang);
        request.setAttribute("chapterTitle", chapterText != null ? chapterText.title() : "");

        if (game.getState() == GameState.SOLVED) {
            request.setAttribute("nextPuzzleMessage",
                    generateNextPuzzleMessage(game, new StringBuilder(), i18n, request));
        }

        if (game.getPuzzle().isBlockedBySeason()) {
            logger.error("Trying to enter a seasonal puzzle that is not yet unlocked");
            response.sendRedirect(url.forPath(Paths.PUZZLE_OVERVIEW));
            return;
        }

        if (game.getType() == PuzzleType.DEFENDER) {
            Test prevTest = testRepo.getLatestTestForGameAndUser(game.getId(), login.getUserId());
            request.setAttribute("previousTest", prevTest);
        }

        switch (game.getType()) {
            case ATTACKER:
                int playerId = playerRepository.getPlayerIdForUserAndGame(login.getUserId(), game.getId());
                if (gameManagingUtils.prepareOpenEquivDuels(game, playerId, request)) {
                    request.getRequestDispatcher(PUZZLE_GAME_EQUIVALENCE_VIEW_JSP).forward(request, response);
                } else {
                    request.getRequestDispatcher(PUZZLE_GAME_ATTACKER_VIEW_JSP).forward(request, response);
                }
                break;
            case DEFENDER:
                request.getRequestDispatcher(PUZZLE_GAME_DEFENDER_VIEW_JSP).forward(request, response);
                break;
            case EQUIVALENCE:
                game.getMutants().forEach(m -> m.setEquivalent(Mutant.Equivalence.PENDING_TEST));
                request.getRequestDispatcher(PUZZLE_GAME_EQUIVALENCE_VIEW_JSP).forward(request, response);
                break;
            default:
                logger.error("Trying to enter puzzle game with unknown type {}", game.getType());
                response.sendRedirect(url.forPath(Paths.PUZZLE_OVERVIEW));
        }
    }

    /**
     * Creates a puzzle game for a given request for the required parameter {@code puzzleId}.
     *
     * <p>If the provided parameter is not valid, the request will abort and return a {@code 400} status code.
     *
     * <p>If a puzzle game can be created, the game is started and the user is redirected to the game page.
     *
     * @param request  the request to create a test.
     * @param response the response to the request.
     * @throws IOException when redirecting fails.
     */
    public void createGame(int userId, HttpServletRequest request, HttpServletResponse response) throws IOException {
        final Optional<Integer> puzzleId = getIntParameter(request, "puzzleId");
        if (puzzleId.isEmpty()) {
            logger.error("Failed to retrieve puzzleId from request.");
            response.setStatus(SC_BAD_REQUEST);
            Redirect.redirectBack(request, response);
            return;
        }

        final Puzzle puzzle = puzzleRepo.getPuzzleForId(puzzleId.get());
        if (puzzle == null) {
            logger.error("Failed to retrieve puzzle from database for puzzleId: {}.", puzzleId);
            response.setStatus(SC_BAD_REQUEST);
            Redirect.redirectBack(request, response);
            return;
        }

        Optional<Puzzle> nextNormalPuzzle = getNextPuzzleForUser(false);
        if (nextNormalPuzzle.isPresent() && nextNormalPuzzle.get().getPuzzleId() != puzzle.getPuzzleId()
                && !puzzle.getChapter().isSeasonalChapter()) {
            logger.error("Cannot create puzzle game for puzzleId: {}. Puzzle is locked.", puzzleId);
            response.setStatus(SC_FORBIDDEN);
            Redirect.redirectBack(request, response);
            return;
        }

        final PuzzleGame game = createPuzzleGame(puzzle, userId);

        if (game == null) {
            logger.error("Failed to create puzzle game for puzzleId: {} and userId: {}.", puzzleId, userId);
            response.setStatus(SC_BAD_REQUEST);
            Redirect.redirectBack(request, response);
            return;
        }

        request.setAttribute(REQUEST_ATTRIBUTE_PUZZLE_GAME, game);

        String path = url.forPath(Paths.PUZZLE_GAME) + "?gameId=" + game.getId();
        response.sendRedirect(path);
    }

    /**
     * Creates a new {@link PuzzleGame} according to the given {@link Puzzle}. Adds
     * the mapped tests and mutants from the {@link Puzzle puzzle}'s class to the
     * game. Adds the user to the game as a player. If any error occurs during the
     * preparation, {@code null} will be returned.
     *
     * @param puzzle {@link Puzzle} to create a {@link PuzzleGame} for.
     * @param uid    User ID of the user who plays the puzzle.
     * @return A fully prepared {@link PuzzleGame} for the given puzzle and user, or
     * {@code null} if any error occurred.
     */
    public PuzzleGame createPuzzleGame(Puzzle puzzle, int uid) {
        String errorMsg = String.format("Error while preparing puzzle game for puzzle %d and user %d.",
                puzzle.getPuzzleId(), uid);

        PuzzleGame game = new PuzzleGame(puzzle, uid);
        if (!game.insert()) {
            logger.error(errorMsg + " Could not insert the puzzle game");
            return null;
        }

        if (!game.addPlayer(DUMMY_ATTACKER_USER_ID, Role.ATTACKER)) {
            logger.error(errorMsg + " Could not add dummy attacker to game.");
            return null;
        }
        if (!game.addPlayer(DUMMY_DEFENDER_USER_ID, Role.DEFENDER)) {
            logger.error(errorMsg + " Could not add dummy defender to game.");
            return null;
        }

        gameManagingUtils.addPredefinedMutantsAndTests(game, true, true);

        if (!game.addPlayer(uid, game.getActiveRole())) {
            logger.error(errorMsg + " Could not add player to the game.");
            return null;
        }

        if (!gameService.startGame(game)) {
            logger.error(errorMsg + " Could not update game state.");
            return null;
        }

        return game;
    }

    @Override
    protected void doPost(HttpServletRequest request,
                          HttpServletResponse response) throws ServletException, IOException {
        if (redirectMutleGame(request, response)) {
            return;
        }
        final HttpSession session = request.getSession();
        final String action = ServletUtils.formType(request);
        switch (action) {
            case "reset":
                previousSubmission.clear();
                Redirect.redirectBack(request, response);
                break;
            case "createTest":
                createTest(request, response, session);
                break;
            case "createMutant":
                createMutant(request, response, session);
                break;
            case "resolveEquivalence":
                resolveEquivalence(request, response, session);
                break;
            default:
                logger.info("Action not recognised: {}", action);
                Redirect.redirectBack(request, response);
                break;
        }
    }

    private boolean redirectMutleGame(HttpServletRequest request, HttpServletResponse response) throws IOException {
        Optional<Integer> gameId = gameId(request);
        if (gameId.isPresent() && mutleRepository.isMutleGame(gameId.get(), login.getUserId())) {
            response.sendRedirect(url.forPath(Paths.MUTLE_PLAY) + "?gameId=" + gameId.get());
            return true;
        }
        return false;
    }

    /**
     * This is used both for equivalence puzzles and for attacker puzzles.
     */
    private void resolveEquivalence(HttpServletRequest request, HttpServletResponse response, HttpSession session)
            throws IOException {
        final Optional<Integer> gameIdOpt = gameId(request);
        if (gameIdOpt.isEmpty()) {
            logger.error("Cannot resolve equivalence for this puzzle. Failed to retrieve gameId from request.");
            response.setStatus(SC_BAD_REQUEST);
            Redirect.redirectBack(request, response);
            return;
        }
        final int gameId = gameIdOpt.get();
        final PuzzleGame game = puzzleRepo.getPuzzleGameForId(gameId);

        if (game.getState() != GameState.ACTIVE) {
            logger.error("Cannot resolve equivalence for this puzzle. Game is not active.");
            response.setStatus(SC_BAD_REQUEST);
            Redirect.redirectBack(request, response);
            return;
        }

        final var mutantId = getIntParameter(request, "equivMutantId");
        if (mutantId.isEmpty()) {
            logger.error("Cannot resolve equivalence for this puzzle. Failed to retrieve equivMutantId from request.");
            response.setStatus(SC_BAD_REQUEST);
            Redirect.redirectBack(request, response);
            return;
        }
        final var mutant = mutantRepo.getMutantById(mutantId.get());

        final var action = getStringParameter(request, "resolveAction");
        if (action.isEmpty()) {
            logger.error("Cannot resolve equivalence for this puzzle. Failed to retrieve resolveAction from request.");
            response.setStatus(SC_BAD_REQUEST);
            Redirect.redirectBack(request, response);
            return;
        }
        final var resolveAction = action.get();
        switch (resolveAction) {
            case "accept":
                if (game.getType() == PuzzleType.EQUIVALENCE) {
                    if (game.getPuzzle().isEquivalent()) {
                        mutant.setEquivalent(Mutant.Equivalence.DECLARED_YES);
                        mutantRepo.updateMutant(mutant);

                        game.setState(GameState.SOLVED);

                        messages.clear();

                        GameSolvedEvent gse = new GameSolvedEvent();
                        gse.setGameId(gameId);
                        notificationService.post(gse);
                    } else {
                        messages.add(I18n.marktr("No, this mutant is not equivalent to the class under test."));
                        game.incrementCurrentRound();

                        ServletUtils.getStringParameter(request, "test")
                                .ifPresent(t -> previousSubmission.setTestCode(t));
                    }
                } else if (game.getType() == PuzzleType.ATTACKER) {
                    mutant.setEquivalent(Mutant.Equivalence.DECLARED_YES);
                    mutantRepo.updateMutant(mutant);
                    messages.add(I18n.marktr("You need to submit a non-equivalent mutant."));
                    game.incrementCurrentRound();
                } else {
                    logger.error("Cannot resolve equivalence for this puzzle type: {}", game.getType());
                }
                puzzleRepo.updatePuzzleGame(game);
                break;
            case "reject":
                final var test = ServletUtils.getStringParameter(request, "test");
                if (test.isEmpty()) {
                    previousSubmission.clear();
                    logger.error("Cannot resolve equivalence for this puzzle. Failed to retrieve test from request.");
                    response.setStatus(SC_BAD_REQUEST);
                    Redirect.redirectBack(request, response);
                    return;
                }
                final String testText = test.get();

                TestSubmittedEvent tse = new TestSubmittedEvent();
                tse.setGameId(gameId);
                tse.setUserId(login.getUserId());
                notificationService.post(tse);

                final var validationMessage = testValidator.validateTestCode(
                        testText, game.getMaxAssertionsPerTest(), game.getCUT().getAssertionLibrary());
                boolean validationSuccess = validationMessage.isValid();

                I18n i18n = i18nService.getI18n(request);

                TestValidatedEvent tve = new TestValidatedEvent();
                tve.setGameId(gameId);
                tve.setUserId(login.getUserId());
                tve.setSuccess(validationSuccess);
                tve.setValidationMessage(validationSuccess ? null : validationMessage.getMessage(i18n));
                notificationService.post(tve);

                if (!validationSuccess) {
                    validationRepository.saveRejectedSubmission(testText, login.getUserId(), gameId, validationMessage);
                    messages.add(validationMessage.getMessage(i18n)).alert();
                    previousSubmission.setTestCode(testText);
                    Redirect.redirectBack(request, response);
                    return;
                }

                Test newTest;
                try {
                    newTest = gameManagingUtils.createTest(gameId, game.getClassId(),
                            testText, login.getUserId(), MODE_PUZZLE_DIR);
                } catch (IOException io) {
                    messages.add(TEST_GENERIC_ERROR_MESSAGE);
                    previousSubmission.setTestCode(testText);
                    Redirect.redirectBack(request, response);
                    return;
                }

                logger.debug("Executing Action resolveEquivalence for mutant {} and test {}", mutantId,
                        newTest.getId());
                TargetExecution compileTestTarget = TargetExecutionDAO.getTargetExecutionForTest(newTest, COMPILE_TEST);

                if (compileTestTarget == null || compileTestTarget.status != TargetExecution.Status.SUCCESS) {
                    logger.debug("compileTestTarget: {}", compileTestTarget);
                    messages.add(TEST_DID_NOT_COMPILE_MESSAGE).alert();

                    if (compileTestTarget != null) {
                        String escapedHtml = StringEscapeUtils.escapeHtml4(compileTestTarget.message);
                        // Extract the line numbers of the errors
                        List<Integer> errorLines = GameManagingUtils.extractErrorLines(compileTestTarget.message);
                        // Store them in the session, so they can be picked up later
                        previousSubmission.setErrorLines(errorLines);
                        // We introduce our decoration
                        String decorate = GameManagingUtils.decorateWithLinksToCode(escapedHtml, true, false);
                        messages.add(decorate).escape(false).alert();
                    }

                    previousSubmission.setTestCode(testText);
                    Redirect.redirectBack(request, response);
                    return;
                }
                TargetExecution testOriginalTarget =
                        TargetExecutionDAO.getTargetExecutionForTest(newTest, TEST_ORIGINAL);
                if (testOriginalTarget.status != TargetExecution.Status.SUCCESS) {
                    logger.debug("testOriginalTarget: {}", testOriginalTarget);
                    messages.add(TEST_DID_NOT_PASS_ON_CUT_MESSAGE).alert();
                    messages.add(testOriginalTarget.message).alert();
                    previousSubmission.setTestCode(testText);
                    Redirect.redirectBack(request, response);
                    return;
                }
                logger.debug("Test {} passed on the CUT", newTest.getId());

                mutationTester.runEquivalenceTest(newTest, mutant); // updates mutant

                if (mutant.getEquivalent() == PROVEN_NO) {
                    logger.debug("Test {} killed mutant {} and proved it non-equivalent", newTest.getId(),
                            mutant.getId());
                    final String message = login.getSimpleUser().getName() + " killed mutant "
                            + mutant.getId() + " in an equivalence duel.";
                    Event notif = new Event(-1, gameId, login.getUserId(), message,
                            EventType.ATTACKER_MUTANT_KILLED_EQUIVALENT, EventStatus.GAME,
                            new Timestamp(System.currentTimeMillis())
                    );
                    eventDAO.insert(notif);

                    var ede = new EquivalenceDuelResultEvent();
                    ede.setGameId(game.getId());
                    ede.setAttackerId(login.getUserId());
                    ede.setMutantId(mutant.getId());
                    ede.setAttackerWon();
                    notificationService.post(ede);

                    game.setState(GameState.SOLVED);
                    messages.clear();

                    GameSolvedEvent gse = new GameSolvedEvent();
                    gse.setGameId(gameId);
                    notificationService.post(gse);
                } else { // ASSUMED_YES
                    messages.add(I18n.marktr("Your test did not kill the mutant. Try again."));
                    previousSubmission.setTestCode(testText); // keep the non-killing test?
                    game.incrementCurrentRound();
                }

                TestTestedMutantsEvent ttme = new TestTestedMutantsEvent();
                ttme.setGameId(gameId);
                ttme.setUserId(login.getUserId());
                ttme.setTestId(newTest.getId());
                notificationService.post(ttme);

                testRepo.updateTest(newTest);
                game.update();
                break;
            default:
                logger.error("Cannot resolve equivalence for this puzzle. Invalid resolveAction: {}", resolveAction);
                response.setStatus(SC_BAD_REQUEST);
                break;
        }
        Redirect.redirectBack(request, response);
    }

    /**
     * Creates a test for an active puzzle game for a given request with the required parameters.
     *
     * <p>If the requesting user is not a defender or the test is not valid, the request will abort
     * and return a {@code 400} status code.
     *
     * <p>If the submitted test solves the puzzle, the puzzle game is finished. Otherwise, the number
     * of submits is incremented by one.
     *
     * <p>After request handling the user is redirected back to the game page.
     *
     * @param request  the request to create a test.
     * @param response the response to the request.
     * @param session  the session of the requesting user.
     * @throws IOException when redirecting fails.
     */
    @SuppressWarnings("Duplicates")
    private void createTest(HttpServletRequest request,
                            HttpServletResponse response,
                            HttpSession session) throws IOException {
        final Optional<Integer> gameIdOpt = gameId(request);
        if (gameIdOpt.isEmpty()) {
            logger.error("Cannot create test for this puzzle. Failed to retrieve gameId from request.");
            response.setStatus(SC_BAD_REQUEST);
            Redirect.redirectBack(request, response);
            return;
        }
        final int gameId = gameIdOpt.get();

        final PuzzleGame game = puzzleRepo.getPuzzleGameForId(gameId);

        if (game == null) {
            logger.error("Failed to retrieve puzzle game from database for gameId: {}.", gameId);
            Redirect.redirectBack(request, response);
            return;
        }

        if (game.getMode() != GameMode.PUZZLE) {
            logger.error("Trying to submit test to non-puzzle game {}.", gameId);
            response.setStatus(SC_BAD_REQUEST);
            Redirect.redirectBack(request, response);
            return;
        }
        if (game.getActiveRole() != Role.DEFENDER) {
            logger.error("Cannot create tests for this puzzle. GameId={}", gameId);
            response.setStatus(SC_BAD_REQUEST);
            Redirect.redirectBack(request, response);
            return;
        }
        if (game.getState() != GameState.ACTIVE) {
            logger.error("Cannot create test for puzzle game {}. Game is not active.", gameId);
            response.setStatus(SC_BAD_REQUEST);
            Redirect.redirectBack(request, response);
            return;
        }

        String testText = request.getParameter("test");
        if (testText == null) {
            logger.error("Cannot create test for puzzle game {}. Provided test is empty.", gameId);
            response.setStatus(SC_BAD_REQUEST);
            Redirect.redirectBack(request, response);
            return;
        }

        TestSubmittedEvent tse = new TestSubmittedEvent();
        tse.setGameId(gameId);
        tse.setUserId(login.getUserId());
        notificationService.post(tse);

        // TODO Why we have testText and not escaped(testText)?
        // Validate the test
        // Do the validation even before creating the mutant
        CodeValidationResult validationMessage = testValidator.validateTestCode(
                testText,
                game.getMaxAssertionsPerTest(),
                game.getCUT().getAssertionLibrary());
        boolean validationSuccess = validationMessage.isValid();

        I18n i18n = i18nService.getI18n(request);

        TestValidatedEvent tve = new TestValidatedEvent();
        tve.setGameId(gameId);
        tve.setUserId(login.getUserId());
        tve.setSuccess(validationSuccess);
        tve.setValidationMessage(validationSuccess ? null : validationMessage.getMessage(i18n));
        notificationService.post(tve);

        if (!validationSuccess) {
            validationRepository.saveRejectedSubmission(testText, login.getUserId(), gameId, validationMessage);
            messages.add(validationMessage.getMessage(i18n)).alert();
            previousSubmission.setTestCode(testText);
            Redirect.redirectBack(request, response);
            return;
        }

        final Test newTest;
        try {
            newTest = gameManagingUtils.createTest(gameId, game.getClassId(), testText, login.getUserId(),
                    MODE_PUZZLE_DIR);
        } catch (IOException e) {
            messages.add(TEST_GENERIC_ERROR_MESSAGE);
            previousSubmission.setTestCode(testText);
            Redirect.redirectBack(request, response);
            return;
        }
        if (newTest == null) {
            messages.addFormatted(TEST_INVALID_MESSAGE, game.getMaxAssertionsPerTest());
            previousSubmission.setTestCode(testText);
            Redirect.redirectBack(request, response);
            return;
        }

        final TargetExecution compileTestTarget = TargetExecutionDAO.getTargetExecutionForTest(newTest, COMPILE_TEST);
        if (!compileTestTarget.status.equals(TargetExecution.Status.SUCCESS)) {
            messages.add(TEST_DID_NOT_COMPILE_MESSAGE).alert();
            // We escape the content of the message for new tests since user can embed there anything
            String escapedHtml = StringEscapeUtils.escapeHtml4(compileTestTarget.message);
            // Extract the line numbers of the errors
            List<Integer> errorLines = GameManagingUtils.extractErrorLines(compileTestTarget.message);
            // Store them in the session so they can be picked up later
            previousSubmission.setErrorLines(errorLines);
            // We introduce our decoration
            String decorate = GameManagingUtils.decorateWithLinksToCode(escapedHtml, true, false);
            messages.add(decorate).escape(false).alert();
            previousSubmission.setTestCode(testText);
            Redirect.redirectBack(request, response);
            return;
        }

        final TargetExecution testOriginalTarget = TargetExecutionDAO.getTargetExecutionForTest(newTest, TEST_ORIGINAL);
        if (!testOriginalTarget.status.equals(TargetExecution.Status.SUCCESS)) {
            messages.add(TEST_DID_NOT_PASS_ON_CUT_MESSAGE).alert();
            messages.add(testOriginalTarget.message).alert();
            previousSubmission.setTestCode(testText);
            Redirect.redirectBack(request, response);
            return;
        }

        messages.add(TEST_PASSED_ON_CUT_MESSAGE);
        previousSubmission.clear();

        messages.add(mutationTester.runTestOnAllMutants(game, newTest));

        TestTestedMutantsEvent ttme = new TestTestedMutantsEvent();
        ttme.setGameId(gameId);
        ttme.setUserId(login.getUserId());
        ttme.setTestId(newTest.getId());
        notificationService.post(ttme);

        // may be // final TestSolvingStrategy solving = Testgame.getTestSolver();
        final TestSolvingStrategy solver = TestSolvingStrategy.get(TestSolvingStrategy.Types.KILLED_ALL_MUTANTS.name());
        if (solver == null) {
            throw new IllegalStateException("Test solving strategy not found. That shouldn't happen.");
        }

        if (!solver.solve(game, newTest)) {
            messages.add(I18n.marktr("Your test did not solve the puzzle. Try another one..."));
            game.incrementCurrentRound();
        } else {
            messages.clear();

            game.setState(GameState.SOLVED);

            GameSolvedEvent gse = new GameSolvedEvent();
            gse.setGameId(gameId);
            gse.setAttackPuzzle(false);
            notificationService.post(gse);
        }
        puzzleRepo.updatePuzzleGame(game);
        Redirect.redirectBack(request, response);
    }

    /**
     * Creates a mutant for an active puzzle game for a given request with the required parameters.
     *
     * <p>If the requesting user is not an attacker or the mutant is not valid, the request will abort
     * and return a {@code 400} status code.
     *
     * <p>If the submitted mutant solves the puzzle, the puzzle game is finished. Otherwise, the number
     * of submits is incremented by one.
     *
     * <p>After request handling the user is redirected back to the game page.
     *
     * @param request  the request to create a mutant.
     * @param response the response to the request.
     * @param session  the session of the requesting user.
     * @throws IOException when redirecting fails.
     */
    private void createMutant(HttpServletRequest request,
                              HttpServletResponse response,
                              HttpSession session) throws IOException {
        final Optional<Integer> gameIdOpt = gameId(request);
        if (gameIdOpt.isEmpty()) {
            logger.error("Cannot create mutant for this puzzle. Failed to retrieve gameId from request.");
            response.setStatus(SC_BAD_REQUEST);
            Redirect.redirectBack(request, response);
            return;
        }
        final int gameId = gameIdOpt.get();

        final PuzzleGame game = puzzleRepo.getPuzzleGameForId(gameId);

        if (game == null) {
            logger.error("Failed to retrieve puzzle game from database for gameId: {}. Aborting.", gameId);
            Redirect.redirectBack(request, response);
            return;
        }

        if (game.getMode() != GameMode.PUZZLE) {
            logger.error("Trying to submit mutant to non-puzzle game {}. Aborting.", gameId);
            response.setStatus(SC_BAD_REQUEST);
            Redirect.redirectBack(request, response);
            return;
        }
        if (game.getActiveRole() != Role.ATTACKER) {
            logger.error("Cannot create mutants for this puzzle (gameId={}). Aborting.", gameId);
            response.setStatus(SC_BAD_REQUEST);
            Redirect.redirectBack(request, response);
            return;
        }
        if (game.getState() != GameState.ACTIVE) {
            logger.error("Cannot create mutant for puzzle game {}. Game is not active. Aborting.", gameId);
            response.setStatus(SC_BAD_REQUEST);
            Redirect.redirectBack(request, response);
            return;
        }

        String mutantText = request.getParameter("mutant");
        if (mutantText == null) {
            logger.error("Cannot create mutant for puzzle game {}. Provided test is empty. Aborting.", gameId);
            response.setStatus(SC_BAD_REQUEST);
            Redirect.redirectBack(request, response);
            return;
        }

        MutantSubmittedEvent mse = new MutantSubmittedEvent();
        mse.setGameId(gameId);
        mse.setUserId(login.getUserId());
        notificationService.post(mse);

        final MutantValidationRuleSet mutantValidatorLevel = game.getMutantValidatorLevel();
        final I18n i18n = i18nService.getI18n(request);

        CodeValidationResult validationResult =
                mutantValidator.validateMutant(game.getCUT().getSourceCode(), mutantText, mutantValidatorLevel, i18n);
        boolean validationSuccess = validationResult.isValid();

        MutantValidatedEvent mve = new MutantValidatedEvent();
        mve.setGameId(gameId);
        mve.setUserId(login.getUserId());
        mve.setSuccess(validationSuccess);
        mve.setValidationMessage(validationSuccess ? null : validationResult.getMessage(i18n));
        notificationService.post(mve);

        if (!validationSuccess) {
            // Mutant is either the same as the CUT or it contains invalid code
            validationRepository.saveRejectedSubmission(mutantText, login.getUserId(), game.getId(), validationResult);
            messages.add(validationResult.getMessage(i18n)).alert();
            Redirect.redirectBack(request, response);
            return;
        }

        final Mutant existingMutant = gameManagingUtils.existingMutant(gameId, mutantText);
        boolean duplicateCheckSuccess = existingMutant == null;

        MutantDuplicateCheckedEvent mdce = new MutantDuplicateCheckedEvent();
        mdce.setGameId(gameId);
        mdce.setUserId(login.getUserId());
        mdce.setSuccess(duplicateCheckSuccess);
        mdce.setDuplicateId(duplicateCheckSuccess ? null : existingMutant.getId());
        notificationService.post(mdce);

        if (!duplicateCheckSuccess) {
            validationRepository.saveDuplicateMutant(mutantText, login.getUserId(), game.getId(), existingMutant.getId());
            messages.add(MUTANT_DUPLICATED_MESSAGE);
            TargetExecution existingMutantTarget =
                    TargetExecutionDAO.getTargetExecutionForMutant(existingMutant, COMPILE_MUTANT);
            if (existingMutantTarget != null && !existingMutantTarget.status.equals(TargetExecution.Status.SUCCESS)
                    && existingMutantTarget.message != null && !existingMutantTarget.message.isEmpty()) {
                // We escape the content of the message for new tests since user can embed there
                // anything
                String escapedHtml = StringEscapeUtils.escapeHtml4(existingMutantTarget.message);
                // Extract the line numbers of the errors
                List<Integer> errorLines = GameManagingUtils.extractErrorLines(existingMutantTarget.message);
                // Store them in the session so they can be picked up later
                previousSubmission.setErrorLines(errorLines);
                // We introduce our decoration
                String decorate = GameManagingUtils.decorateWithLinksToCode(escapedHtml, false, true);
                messages.add(decorate).escape(false);
            }
            previousSubmission.setMutantCode(mutantText);
            Redirect.redirectBack(request, response);
            return;
        }
        final Mutant newMutant =
                gameManagingUtils.createMutant(gameId, game.getClassId(), mutantText, login.getUserId(),
                        MODE_PUZZLE_DIR);
        if (newMutant == null) {
            messages.add(MUTANT_CREATION_ERROR_MESSAGE);
            previousSubmission.setMutantCode(mutantText);
            logger.error("Error creating mutant for puzzle game. Game: {}, Class: {}, User: {}. Aborting.",
                    gameId, game.getClassId(), login.getUserId());
            Redirect.redirectBack(request, response);
            return;
        }

        final TargetExecution compileMutantTarget = TargetExecutionDAO.getTargetExecutionForMutant(newMutant,
                COMPILE_MUTANT);
        boolean compileSuccess = compileMutantTarget != null
                && compileMutantTarget.status == TargetExecution.Status.SUCCESS;
        String errorMessage = (compileMutantTarget != null
                && compileMutantTarget.message != null
                && !compileMutantTarget.message.isEmpty())
                ? compileMutantTarget.message : null;

        MutantCompiledEvent mce = new MutantCompiledEvent();
        mce.setGameId(gameId);
        mce.setUserId(login.getUserId());
        mce.setMutantId(newMutant.getId());
        mce.setSuccess(compileSuccess);
        mce.setErrorMessage(errorMessage);
        notificationService.post(mce);

        if (!compileSuccess) {
            messages.add(MUTANT_UNCOMPILABLE_MESSAGE).alert();
            if (errorMessage != null) {
                // We escape the content of the message for new tests since user can embed there anything
                String escapedHtml = StringEscapeUtils.escapeHtml4(errorMessage);
                // Extract the line numbers of the errors
                List<Integer> errorLines = GameManagingUtils.extractErrorLines(errorMessage);
                // Store them in the session so they can be picked up later
                previousSubmission.setErrorLines(errorLines);
                // We introduce our decoration
                String decorate = GameManagingUtils.decorateWithLinksToCode(escapedHtml, false, true);
                messages.add(decorate).escape(false).alert();
            }
            previousSubmission.setMutantCode(mutantText);
            Redirect.redirectBack(request, response);
            return;
        }

        messages.add(MUTANT_COMPILED_MESSAGE);
        previousSubmission.clear();
        messages.add(mutationTester.runAllTestsOnMutant(game, newMutant));

        MutantTestedEvent mte = new MutantTestedEvent();
        mte.setGameId(gameId);
        mte.setUserId(login.getUserId());
        mte.setMutantId(newMutant.getId());
        notificationService.post(mte);

        // may be // final MutantSolvingStrategy solving = game.getMutantSolver();
        final MutantSolvingStrategy solver = MutantSolvingStrategy.get(SURVIVED_ALL_MUTANTS.name());
        if (solver == null) {
            throw new IllegalStateException("Mutant solving strategy not found. That shouldn't happen.");
        }

        if (!solver.solve(game, newMutant)) {
            messages.add(I18n.marktr("Your mutant did not solve the puzzle. Try another one..."));
            game.incrementCurrentRound();
        } else {
            messages.add(I18n.marktr("Your mutant survived all tests! Now you need to prove it is not equivalent."));
            newMutant.setEquivalent(Mutant.Equivalence.PENDING_TEST);
            mutantRepo.updateMutant(newMutant);
        }
        puzzleRepo.updatePuzzleGame(game);
        Redirect.redirectBack(request, response);
    }

    /**
     * Retrieves the first puzzle that has not been solved yet by the logged-in user.
     *
     * @param seasonal If true, check the first available seasonal puzzle. If false, check the first available
     *                 non-seasonal puzzle.
     * @return The next puzzle for the given user, or an empty Optional if no puzzle is available / all puzzles were
     * solved.
     */
    private Optional<Puzzle> getNextPuzzleForUser(boolean seasonal) {
        for (PuzzleChapter puzzleChapter : puzzleRepo.getPuzzleChapters()) {
            if (puzzleChapter.isSeasonalChapter() == seasonal) {
                for (Puzzle puzzle : puzzleRepo.getPuzzlesForChapterId(puzzleChapter.getId())) {
                    // TODO Should he make PuzzleDAO inject dependencies instead
                    PuzzleGame playedGame = puzzleRepo.getLatestPuzzleGameForPuzzleAndUser(
                            puzzle.getPuzzleId(),
                            login.getUserId()
                    );

                    if (playedGame == null // Not yet played this puzzle
                            || (playedGame.getState() != GameState.SOLVED) // played but not yet solved.
                    ) {
                        // first not solved puzzle
                        return Optional.of(puzzle);
                    }
                }
            }
        }
        return Optional.empty();
    }

    private String generateNextPuzzleMessage(PuzzleGame game, StringBuilder message, I18n i18n,
                                             HttpServletRequest request) {
        int currentChapter = game.getPuzzle().getChapterId();
        int currentPositionInChapter = game.getPuzzle().getPosition();

        /*
         * Find the next puzzle in the same chapter or the first puzzle in the next not empty chapters.
         *
         * {@link PuzzleGameManager#getNextPuzzleForUser(int)} cannot be used here, because the puzzle is marked as
         * solved only after this message is generated.
         */
        var puzzleChapters = puzzleRepo.getPuzzleChapters();
        boolean currentChapterIsSeasonal = puzzleChapters.stream()
                .filter(puzzleChapter -> puzzleChapter.getId() == currentChapter)
                .findFirst()
                .map(PuzzleChapter::isSeasonalChapter)
                .orElse(false);
        for (PuzzleChapter puzzleChapter : puzzleChapters) {
            // Check in the current chapter and later chapters of the same type
            if (puzzleChapter.getId() >= currentChapter
                    && puzzleChapter.isSeasonalChapter() == currentChapterIsSeasonal
                    && puzzleChapter.isVisible()) {
                /*
                 * This returns the puzzles ordered by position and (hopefully)
                 * an empty, not-null list if there are no puzzles
                 */
                for (Puzzle puzzle : puzzleRepo.getPuzzlesForChapterId(puzzleChapter.getId())) {
                    if (puzzle.isBlockedBySeason()) {
                        //If this puzzle is an invisible seasonal puzzle, all other puzzles in this chapter will be too.
                        if (puzzleChapter.getId() == currentChapter) {
                            message.append(i18n.tr(
                                    "You solved today's puzzle, come back tomorrow for the next one! (<a href='{0}'>Advent Calendar</a>).",
                                    url.forPath(Paths.SEASONAL_CHAPTERS)
                            ));
                            return message.toString();
                        }
                        break;
                    }

                    if (puzzleChapter.getId() == currentChapter
                            && puzzle.getPosition() <= currentPositionInChapter) {
                        // Skip past and current puzzles in the same chapter
                        continue;
                    }
                    // Skip already solved puzzles
                    // TODO Should he make PuzzleDAO inject dependencies instead
                    PuzzleGame playedGame = puzzleRepo.getLatestPuzzleGameForPuzzleAndUser(puzzle.getPuzzleId(),
                            login.getUserId());

                    if (playedGame == null // Not yet played this puzzle
                            || (playedGame.getState() != GameState.SOLVED) // played but not yet solved.
                    ) {
                        var puzzleOverview = puzzleChapter.isSeasonalChapter() ? Paths.SEASONAL_CHAPTERS : Paths.PUZZLE_OVERVIEW;
                        if (puzzleChapter.getId() > currentChapter) {
                            setChapterCompletionText(request, currentChapter, i18n);
                            var chapterText = puzzleRepo.getPuzzleChapterText(
                                    puzzleChapter.getId(),
                                    i18n.getLocale().getLanguage()
                            );
                            message.append(i18n.tr("""
                                            <br>
                                            You solved all the puzzles of the current chapter!
                                            Start with the
                                            <a href="{0}?puzzleId={1,number,#}">first puzzle</a>
                                            of the next chapter "{2}", or go back to the
                                            <a href="{3}">Puzzle Overview</a>.
                                            """,
                                    url.forPath(Paths.PUZZLE_GAME),
                                    puzzle.getPuzzleId(),
                                    chapterText.title(),
                                    url.forPath(puzzleOverview)
                            ));
                        } else {
                            message.append(i18n.tr("""
                                            Try to solve the
                                            <a href="{0}?puzzleId={1,number,#}">next Puzzle</a>,
                                            or go back to the
                                            <a href="{2}">Puzzle Overview</a>.
                                            """,
                                    url.forPath(Paths.PUZZLE_GAME),
                                    puzzle.getPuzzleId(),
                                    url.forPath(puzzleOverview)
                            ));
                        }
                        return message.toString();
                    }
                }
            }
        }

        /*
         * If we got here, the user has solved all the puzzles in a chapter
         */
        setChapterCompletionText(request, currentChapter, i18n);
        message.append(" ").append(
                i18n.tr(
                        "You solved all the puzzles of the current chapter, go back to the <a href=\"{0}\">Puzzle Overview</a>.",
                        url.forPath(Paths.PUZZLE_GAME)
                )
        );
        return message.toString();
    }

    private void setChapterCompletionText(HttpServletRequest request, int chapterId, I18n i18n) {
        var chapterText = puzzleRepo.getPuzzleChapterTextWithFallback(
                chapterId,
                i18n.getLocale().getLanguage(),
                i18nService.getDefaultLocale().getLanguage()
        );
        request.setAttribute("chapterCompletionText",
                chapterText != null ? chapterText.completionText() : null);
    }
}
