package org.atorma.tictactoe.game.state;

public record GameStateDTO(
        int connectHowMany,
        Board board,
        Piece nextPlayer) { }
