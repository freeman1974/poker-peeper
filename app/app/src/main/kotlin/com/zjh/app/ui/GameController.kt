package com.zjh.app.ui

import com.zjh.app.data.Api
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import zjh.ai.ActionType
import zjh.engine.GameSession
import zjh.engine.HandEvaluator
import zjh.model.RuleConfig

/** Abstracts whether the game state lives locally or on the Go backend. */
interface GameController {
    suspend fun start(): TableUi
    suspend fun act(action: String): TableUi
    suspend fun refresh(): TableUi
    suspend fun newHand(): TableUi
}

class LocalController(config: RuleConfig, heroSeat: Int) : GameController {
    private val session = GameSession(config, heroSeat)
    private val evaluator = HandEvaluator(config)

    override suspend fun start(): TableUi = withContext(Dispatchers.Default) { snapshot() }

    override suspend fun refresh(): TableUi = start()

    override suspend fun act(action: String): TableUi = withContext(Dispatchers.Default) {
        session.heroAct(ActionType.valueOf(action))
        snapshot()
    }

    override suspend fun newHand(): TableUi = withContext(Dispatchers.Default) {
        session.startHand()
        snapshot()
    }

    private fun snapshot(): TableUi {
        val advice = if (session.phase.name == "BETTING" && !session.hero.folded) session.heroAdvice() else null
        val rank = evaluator.evaluate(session.hero.cards)
        return TableUi(
            heroSeat = session.heroSeat,
            seats = session.players.map { p ->
                SeatUi(
                    seat = p.seat,
                    name = p.name,
                    cards = p.cards.map { it.toUi() },
                    chips = p.chips,
                    folded = p.folded,
                    isHero = p.seat == session.heroSeat,
                )
            },
            pot = session.pot,
            currentBet = session.currentBet,
            round = session.round,
            phase = session.phase.name,
            winners = session.winnerSeats.toSet(),
            message = session.message,
            heroHandName = rank.cnName,
            callAmount = session.callAmountFor(session.hero),
            advice = advice?.let {
                AdviceUi(it.action.name, it.action.cnName, it.winRate, it.potOdds, it.evCall, it.reason, it.confidence)
            },
            source = "local",
        )
    }
}

class RemoteController(
    private val baseUrl: String,
    private val config: RuleConfig,
    private val heroSeat: Int,
) : GameController {
    private var gameId: String? = null

    override suspend fun start(): TableUi = withContext(Dispatchers.IO) {
        val (id, state) = Api.createGame(baseUrl.trimEnd('/'), config, heroSeat)
        gameId = id
        val advice = try {
            Api.advice(baseUrl.trimEnd('/'), id)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
        state.toTableUi(advice).copy(source = "remote")
    }

    override suspend fun act(action: String): TableUi = withContext(Dispatchers.IO) {
        val id = gameId ?: throw IllegalStateException("no active game")
        val (state, advice) = Api.act(baseUrl.trimEnd('/'), id, action)
        state.toTableUi(advice).copy(source = "remote")
    }

    override suspend fun refresh(): TableUi = withContext(Dispatchers.IO) {
        val id = checkNotNull(gameId)
        val url = baseUrl.trimEnd('/')
        val state = Api.state(url, id)
        val advice = if (state.phase == "BETTING" && state.players.none { it.seat == state.heroSeat && it.folded }) {
            Api.advice(url, id)
        } else null
        state.toTableUi(advice)
    }

    override suspend fun newHand(): TableUi = start()
}
